package com.openloom.core.service.impl.flow;

import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.exception.ConcurrentModifyException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizData.BizValueKeys;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysBizFlowDraftEntity;
import com.openloom.core.domain.flow.proxy.SysBizFlowDraftEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import com.openloom.core.service.impl.bizData.BizDataService;
import com.openloom.core.kernel.base.CompEntity;

/**
 * 业务数据发起草稿服务实现：只承载 {@code sys_biz_flow_draft} 自身（未生效数据）的读写与状态流转，
 * 不解析模型字段、不建业务行；业务行落库时机由对外门面按业务开关决定。
 * <p>数据合并与并发口径与编辑流程暂存（{@link BizDataService} 的 pending 链路）同构：展示形态 JSON 中
 * 主表键归一化后覆盖、子表 code（数组值）整体替换、移除附件取并集去重，归一化后无实质变化不推进版本；
 * 有变化时按 version 做 CAS（SET 取新版本、WHERE 取提交基线），更新 0 行按并发冲突报错。</p>
 */
@Component
@Valid
@XSlf4j
public class FlowDraftService extends BaseService<SysBizFlowDraftEntity, SysBizFlowDraftEntityProxy>
        implements IFlowDraftService {

    /**
     * 并发冲突的统一提示（与编辑流程暂存/业务行 CAS 同一文案，前端按此引导重新加载表单）
     */
    private static final String CONFLICT_MESSAGE = "你的改动尚未保存，请重新加载表单后再处理";

    /**
     * 按实例查询未生效数据行（不限状态，已 APPLIED/INVALID 的历史行也会返回）
     *
     * @param instanceId 流程实例ID
     * @return 未生效数据行；不存在时为null
     */
    @Override
    public SysBizFlowDraftEntity findByInstanceId(Long instanceId) {
        if (instanceId == null) {
            return null;
        }
        return db.queryable(SysBizFlowDraftEntity.class)
                .where(d -> d.instanceId().eq(instanceId))
                .firstOrNull();
    }

    /**
     * 按实例查询活跃未生效数据行（status=DRAFT 或 PENDING）
     *
     * @param instanceId 流程实例ID
     * @return 未生效数据行；已入库/已失效或不存在时返回null
     */
    @Override
    public SysBizFlowDraftEntity findActiveByInstanceId(Long instanceId) {
        if (instanceId == null) {
            return null;
        }
        return db.queryable(SysBizFlowDraftEntity.class)
                .where(d -> d.instanceId().eq(instanceId))
                .where(d -> d.status().in(List.of(FlowConst.DRAFT_STATUS_DRAFT, FlowConst.DRAFT_STATUS_PENDING)))
                .firstOrNull();
    }

    /**
     * 按前端创建模式草稿容器ID查询（保存幂等键）
     *
     * @param sourceDraftId 前端草稿容器ID
     * @return 未生效数据行；不存在时为null
     */
    @Override
    public SysBizFlowDraftEntity findBySourceDraftId(Long sourceDraftId) {
        if (sourceDraftId == null) {
            return null;
        }
        return db.queryable(SysBizFlowDraftEntity.class)
                .where(d -> d.sourceDraftId().eq(sourceDraftId))
                .firstOrNull();
    }

    /**
     * 创建未生效数据行（status=DRAFT，version=1）
     *
     * @param instanceId     预生成的流程实例ID
     * @param businessId     业务ID
     * @param modelId        数据模型ID
     * @param dataId         预留业务数据ID（入库时作主键）
     * @param data           展示形态表单数据（含子表数组）
     * @param sourceDraftId  前端草稿容器ID（幂等键，可为空）
     * @param removedFileIds 本次从表单移除的附件ID，可为空
     * @throws InsertException 写入行数为0（插入被拦截）
     */
    @Override
    @Transaction
    public void create(Long instanceId, Long businessId, Long modelId, Long dataId, Map<String, Object> data,
                       Long sourceDraftId, List<Long> removedFileIds) {
        AssertUtils.notNull(instanceId, "流程实例ID不能为空");
        AssertUtils.notNull(businessId, "业务ID不能为空");
        AssertUtils.notNull(modelId, "数据模型ID不能为空");
        AssertUtils.notNull(dataId, "业务数据ID不能为空");
        var draft = new SysBizFlowDraftEntity();
        draft.setInstanceId(instanceId);
        draft.setBusinessId(businessId);
        draft.setModelId(modelId);
        draft.setDataId(dataId);
        draft.setStatus(FlowConst.DRAFT_STATUS_DRAFT);
        draft.setVersion(1L);
        draft.setData(JsonUtils.serialize(data == null ? new LinkedHashMap<String, Object>() : data));
        draft.setSourceDraftId(sourceDraftId);
        //本表显式声明 compId（非 CompEntity），插入拦截器不自动填充，与编辑流程暂存同口径手工补齐
        draft.setCompId(AuthSupport.getCompId());
        var removed = distinctFileIds(removedFileIds);
        if (!removed.isEmpty()) {
            draft.setRemovedFileIds(JsonUtils.serialize(removed));
        }
        if (db.insertable(draft).executeRows() == 0) {
            throw new InsertException();
        }
    }

    /**
     * 合并保存（草稿续存与审批期间的任务提交共用）：主表键覆盖、子表键整体替换、移除附件取并集，
     * 有实质变化时按 version CAS 推进到 +1
     *
     * @param instanceId      流程实例ID
     * @param data            本次提交的表单数据（key=列名，可含子表模型code）
     * @param removedFileIds  本次从表单移除的附件ID，可为空
     * @param expectedVersion 提交携带的基线版本
     * @return 合并后的版本；无变化时原样返回基线
     * @throws ConcurrentModifyException 活跃行不存在或基线版本已失效
     */
    @Override
    @Transaction
    public Long merge(Long instanceId, Map<String, Object> data, List<Long> removedFileIds, Long expectedVersion) {
        AssertUtils.notNull(instanceId, "流程实例ID不能为空");
        AssertUtils.notNull(expectedVersion, "版本号不能为空");
        var draft = findActiveByInstanceId(instanceId);
        if (draft == null) {
            //活跃行已终结（已入库/已失效/已删除）：提交基线不再有效，按并发冲突引导重新加载
            log.warn("发起草稿数据行不存在或已终结: instanceId={}, 基准版本={}", instanceId, expectedVersion);
            throw new ConcurrentModifyException(CONFLICT_MESSAGE);
        }
        if (!Objects.equals(draft.getVersion(), expectedVersion)) {
            log.warn("发起草稿数据合并基准版本已失效: instanceId={}, 基准版本={}, 当前版本={}",
                    instanceId, expectedVersion, draft.getVersion());
            throw new ConcurrentModifyException(CONFLICT_MESSAGE);
        }
        //附件移除累积为并集：多批编辑各自移除的附件都要在入库后清理
        var removed = parseRemovedFileIds(draft.getRemovedFileIds());
        var removedChanged = addAllDistinct(removed, removedFileIds);
        var display = parseDraftData(draft.getData());
        var dataChanged = mergeDraftRows(display, data);
        if (!dataChanged && !removedChanged) {
            return draft.getVersion();
        }
        var nextVersion = expectedVersion + 1;
        var rows = db.updatable(SysBizFlowDraftEntity.class)
                .setColumns(d -> {
                    d.data().set(JsonUtils.serialize(display));
                    if (!removed.isEmpty()) {
                        d.removedFileIds().set(JsonUtils.serialize(removed));
                    }
                    d.version().set(nextVersion);
                })
                .where(d -> d.id().eq(draft.getId()))
                .where(d -> d.version().eq(expectedVersion))
                .executeRows();
        if (rows == 0) {
            //基线是刚读出来的，CAS 仍落空说明读取与写入之间又有人提交；不重放（重放会读到旧快照原地打转），
            //直接引导用户刷新拿到最新基线与数据
            log.warn("发起草稿数据写入基准版本已失效: instanceId={}, 基准版本={}", instanceId, expectedVersion);
            throw new ConcurrentModifyException(CONFLICT_MESSAGE);
        }
        return nextVersion;
    }

    /**
     * 提交（DRAFT → PENDING）并落单据号
     *
     * @param instanceId     流程实例ID
     * @param billNo         提交时取得的单据号（无单据号字段的模型可为空）
     * @param data           提交的最终表单数据（覆盖展示形态），可为空
     * @param removedFileIds 本次移除的附件ID，可为空
     * @throws UpdateException 活跃行不存在或已不在 DRAFT 状态
     */
    @Override
    @Transaction
    public void markSubmitted(Long instanceId, String billNo, Map<String, Object> data, List<Long> removedFileIds) {
        AssertUtils.notNull(instanceId, "流程实例ID不能为空");
        var formData = data == null || data.isEmpty() ? null : data;
        var removed = distinctFileIds(removedFileIds);
        var rows = db.updatable(SysBizFlowDraftEntity.class)
                .setColumns(d -> {
                    d.status().set(FlowConst.DRAFT_STATUS_PENDING);
                    if (StringUtils.isNotEmpty(billNo)) {
                        d.billNo().set(billNo);
                    }
                    if (formData != null) {
                        d.data().set(JsonUtils.serialize(formData));
                    }
                    //空清单不覆盖已累计的待清理附件，避免历史移除项在提交时被丢弃
                    if (!removed.isEmpty()) {
                        d.removedFileIds().set(JsonUtils.serialize(removed));
                    }
                })
                .where(d -> d.instanceId().eq(instanceId))
                .where(d -> d.status().eq(FlowConst.DRAFT_STATUS_DRAFT))
                .executeRows();
        if (rows == 0) {
            log.warn("发起草稿提交状态流转落空: instanceId={}", instanceId);
            throw new UpdateException("未生效数据已提交或已失效，请重新加载表单后再处理");
        }
    }

    /**
     * 审批通过并已写入业务行（PENDING → APPLIED）
     *
     * @param instanceId 流程实例ID
     */
    @Override
    @Transaction
    public void markApplied(Long instanceId) {
        if (instanceId == null) {
            return;
        }
        //已生效/已失效行不再变更：重复调用幂等 no-op
        db.updatable(SysBizFlowDraftEntity.class)
                .setColumns(d -> d.status().set(FlowConst.DRAFT_STATUS_APPLIED))
                .where(d -> d.instanceId().eq(instanceId))
                .where(d -> d.status().eq(FlowConst.DRAFT_STATUS_PENDING))
                .executeRows();
    }

    /**
     * 非通过终态（作废/强制结束/异常终止）：活跃行置 INVALID 留档
     *
     * @param instanceId 流程实例ID
     */
    @Override
    @Transaction
    public void invalidate(Long instanceId) {
        if (instanceId == null) {
            return;
        }
        //终态化幂等：只有活跃行（DRAFT/PENDING）需要置失效，已 APPLIED/INVALID 保持原状
        db.updatable(SysBizFlowDraftEntity.class)
                .setColumns(d -> d.status().set(FlowConst.DRAFT_STATUS_INVALID))
                .where(d -> d.instanceId().eq(instanceId))
                .where(d -> d.status().in(List.of(FlowConst.DRAFT_STATUS_DRAFT, FlowConst.DRAFT_STATUS_PENDING)))
                .executeRows();
    }

    /**
     * 物理删除未生效数据行（发起人取消草稿用）
     *
     * @param instanceId 流程实例ID
     */
    @Override
    @Transaction
    public void deleteByInstanceId(Long instanceId) {
        if (instanceId == null) {
            return;
        }
        //物理删除：本表两个唯一索引（instanceId/sourceDraftId）不含 deleted 列，逻辑删除会残留占位导致
        //同容器再次保存撞唯一索引；草稿本身无留档价值（作废/驳回已由 INVALID 留痕）
        db.deletable(SysBizFlowDraftEntity.class)
                .where(d -> d.instanceId().eq(instanceId))
                .allowDeleteStatement(true)
                .executeRows();
    }

    /**
     * 批量查询实例对应的单据号（status=PENDING，业务行尚未落库时的展示回退）
     *
     * @param instanceIds 流程实例ID集合
     * @return 实例ID→单据号；无单据号者缺键
     */
    @Override
    public Map<Long, String> billNoByInstanceIds(Collection<Long> instanceIds) {
        var result = new LinkedHashMap<Long, String>();
        if (ListUtils.isEmpty(instanceIds)) {
            return result;
        }
        var ids = instanceIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return result;
        }
        //一次批量查询，只投影 instanceId/billNo 两列（展示形态 JSON 为长文本，列表回填无需读取）
        var rows = db.queryable(SysBizFlowDraftEntity.class)
                .where(d -> d.instanceId().in(ids))
                .where(d -> d.status().eq(FlowConst.DRAFT_STATUS_PENDING))
                .where(d -> d.billNo().isNotNull())
                .select(d -> Select.of(SysBizFlowDraftEntity.class, d.FETCHER.instanceId().billNo()))
                .toList();
        for (var row : rows) {
            if (row.getInstanceId() != null && StringUtils.isNotEmpty(row.getBillNo())) {
                result.putIfAbsent(row.getInstanceId(), row.getBillNo());
            }
        }
        return result;
    }

    /**
     * 解析未生效数据行的展示形态 JSON
     *
     * @param json data列JSON文本
     * @return 数据Map（保持插入顺序）；内容为空时返回空Map
     */
    private static Map<String, Object> parseDraftData(String json) {
        if (StringUtils.isEmpty(json)) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> parsed = JsonUtils.deserialize(json, Map.class);
        return parsed == null ? new LinkedHashMap<>() : new LinkedHashMap<>(parsed);
    }

    /**
     * 解析未生效数据行的待清理附件 JSON
     *
     * @param json removedFileIds列JSON文本
     * @return 附件ID列表；内容为空或损坏时返回空列表
     */
    private static List<Long> parseRemovedFileIds(String json) {
        if (StringUtils.isEmpty(json)) {
            return new ArrayList<>();
        }
        //显式声明 List<?>（不能用 var：deserialize 的 T 无目标类型会推断为 Object）
        List<?> parsed = JsonUtils.deserialize(json, List.class);
        var ids = new ArrayList<Long>();
        if (parsed == null) {
            return ids;
        }
        for (var item : parsed) {
            if (item instanceof Number number) {
                ids.add(number.longValue());
            } else if (item != null) {
                try {
                    ids.add(Long.valueOf(String.valueOf(item)));
                } catch (NumberFormatException ignored) {
                    //非数字项忽略
                }
            }
        }
        return ids;
    }

    /**
     * 附件ID去空去重（保持提交顺序）
     *
     * @param fileIds 原始附件ID列表（可空）
     * @return 去空去重后的列表
     */
    private static List<Long> distinctFileIds(List<Long> fileIds) {
        if (ListUtils.isEmpty(fileIds)) {
            return new ArrayList<>();
        }
        var ids = new LinkedHashSet<Long>();
        for (var fileId : fileIds) {
            if (fileId != null) {
                ids.add(fileId);
            }
        }
        return new ArrayList<>(ids);
    }

    /**
     * 把本次附件清单并入累计清单
     *
     * @param target 累计清单（就地修改）
     * @param source 本次清单（可空）
     * @return true=累计清单有新增项
     */
    private static boolean addAllDistinct(List<Long> target, List<Long> source) {
        if (ListUtils.isEmpty(source)) {
            return false;
        }
        var changed = false;
        for (var fileId : source) {
            if (fileId != null && !target.contains(fileId)) {
                target.add(fileId);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * 合并展示形态（不连库的纯语义）：主表键归一化后与展示形态同值则跳过，有差异才覆盖；
     * 数组/对象值（子表code与对象引用）整体替换且无条件视为已变——行级数值形态跨端不一致、嵌套结构
     * 无法可靠判等，保守按已变处理。就地修改入参，不改动不推版本。
     *
     * @param display 展示形态（可变，就地合并）
     * @param data    本次提交的表单数据（可空）
     * @return true=存在实质变化（调用方据此推进版本）
     */
    private static boolean mergeDraftRows(Map<String, Object> display, Map<String, Object> data) {
        if (data == null || data.isEmpty()) {
            return false;
        }
        var changed = false;
        for (var entry : data.entrySet()) {
            var key = entry.getKey();
            if (key == null) {
                continue;
            }
            var value = entry.getValue();
            if (value instanceof Collection<?> || value instanceof Object[] || value instanceof Map<?, ?>) {
                display.put(key, value);
                changed = true;
                continue;
            }
            var nextKey = BizValueKeys.normalizedKey(null, value);
            var oldKey = BizValueKeys.normalizedKey(null, display.get(key));
            if (Objects.equals(nextKey, oldKey)) {
                continue;
            }
            display.put(key, value);
            changed = true;
        }
        return changed;
    }
}
