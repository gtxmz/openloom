package com.openloom.core.service.flow;

import com.openloom.core.domain.flow.SysBizFlowDraftEntity;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import com.openloom.core.service.bizData.IBizDataService;

/**
 * 业务数据发起草稿服务：承载「保存未提交」与「已提交待入库」两种未生效数据形态
 * （见 {@link com.openloom.core.domain.flow.FlowConst#DRAFT_STATUS_DRAFT} 等状态常量）。
 * <p>本服务只做未生效数据自身的读写与状态流转，不建业务行、不解析模型字段：
 * 业务行落库时机由 {@link IBizDataService} 的门面按业务开关决定。</p>
 */
public interface IFlowDraftService {

    /**
     * 按实例查询未生效数据行（不限状态，已 APPLIED/INVALID 的历史行也会返回）
     *
     * @param instanceId 流程实例ID
     * @return 未生效数据行；不存在时为null
     */
    SysBizFlowDraftEntity findByInstanceId(Long instanceId);

    /**
     * 按实例查询活跃未生效数据行（status=DRAFT 或 PENDING）
     *
     * @param instanceId 流程实例ID
     * @return 未生效数据行；已入库/已失效或不存在时返回null
     */
    SysBizFlowDraftEntity findActiveByInstanceId(Long instanceId);

    /**
     * 按前端创建模式草稿容器ID查询（保存幂等键）
     *
     * @param sourceDraftId 前端草稿容器ID
     * @return 未生效数据行；不存在时为null
     */
    SysBizFlowDraftEntity findBySourceDraftId(Long sourceDraftId);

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
     */
    void create(Long instanceId, Long businessId, Long modelId, Long dataId, Map<String, Object> data,
                Long sourceDraftId, List<Long> removedFileIds);

    /**
     * 合并保存（草稿续存与审批期间的任务提交共用）：主表键覆盖、子表键整体替换、移除附件取并集，
     * 有实质变化时按 version CAS 推进到 +1
     *
     * @param instanceId      流程实例ID
     * @param data            本次提交的表单数据（key=列名，可含子表模型code）
     * @param removedFileIds  本次从表单移除的附件ID，可为空
     * @param expectedVersion 提交携带的基线版本
     * @return 合并后的版本；无变化时原样返回基线
     * @throws com.openloom.common.exception.ConcurrentModifyException 基线版本已失效
     */
    Long merge(Long instanceId, Map<String, Object> data, List<Long> removedFileIds, Long expectedVersion);

    /**
     * 提交（DRAFT → PENDING）并落单据号
     *
     * @param instanceId 流程实例ID
     * @param billNo     提交时取得的单据号（无单据号字段的模型可为空）
     * @param data       提交的最终表单数据（覆盖展示形态），可为空
     * @param removedFileIds 本次移除的附件ID，可为空
     */
    void markSubmitted(Long instanceId, String billNo, Map<String, Object> data, List<Long> removedFileIds);

    /**
     * 审批通过并已写入业务行（PENDING → APPLIED）
     *
     * @param instanceId 流程实例ID
     */
    void markApplied(Long instanceId);

    /**
     * 非通过终态（作废/强制结束/异常终止）：活跃行置 INVALID 留档
     *
     * @param instanceId 流程实例ID
     */
    void invalidate(Long instanceId);

    /**
     * 物理删除未生效数据行（发起人取消草稿用）
     *
     * @param instanceId 流程实例ID
     */
    void deleteByInstanceId(Long instanceId);

    /**
     * 批量查询实例对应的单据号（status=PENDING，业务行尚未落库时的展示回退）
     *
     * @param instanceIds 流程实例ID集合
     * @return 实例ID→单据号；无单据号者缺键
     */
    Map<Long, String> billNoByInstanceIds(Collection<Long> instanceIds);
}
