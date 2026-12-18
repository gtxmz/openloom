package com.openloom.core.service.impl.bizData;

import com.easy.query.core.api.client.EasyQueryClient;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.basic.api.flat.MapQueryable;
import com.easy.query.core.basic.jdbc.executor.internal.enumerable.JdbcStreamResult;
import com.easy.query.core.common.MapValue;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.*;
import com.openloom.common.utils.*;
import com.openloom.core.domain.bizData.*;
import com.openloom.core.domain.bizData.proxy.SysBizDataTemplateEntityProxy;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.flow.*;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.*;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.file.IFileCleanupService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.bizDesign.ContentSanitizer;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;
import tools.jackson.core.type.TypeReference;

import java.sql.Clob;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.FIELD_KEY_PATTERN;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import static com.openloom.core.service.impl.schema.DynamicTableFacade.columnName;
import com.openloom.core.service.impl.auth.AuthSupport;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import static com.openloom.core.service.impl.bizData.BizDataSchemaSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataFilterSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataRowSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataBillSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataTypes.*;

/**
 * {@code BizDataService} 拆分协作类：Audit 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataAuditService {

    @Inject
    private BizChangeLogStore changeLogStore;
    @Inject
    private IUserService userService;
    @Inject
    private EasyEntityQuery db;

    /**
         * 解析写入基准版本（Level 2 不相交自动合并）。
         *
         * <p>基线一致就用基线；基线落后时，把「本次提交想改的字段」与「基线之后别人实际改过的字段」求交集：
         * 交集为空说明两人改的不是同一处，用当前版本重放本次写入即可，用户不必重填整单；
         * 交集非空才是真正的丢更新风险，报出交集字段让用户刷新后处理。</p>
         *
         * <p>这一级把冲突失败从「有人动过就失败」降到「真撞同一字段才失败」。会签与并行网关下
         * 每人的前端基线都是自己打开页面那一刻的版本，锁只串行化写入顺序，消灭不了基线过期。</p>
         *
         * @param modelId         数据模型ID
         * @param dataId          业务数据ID
         * @param rowCreateTime   数据行创建时间（变更日志分片路由键）
         * @param expectedVersion 提交携带的基线版本
         * @param currentVersion  数据行当前版本
         * @param intentKeys      本次提交的意图字段（主表列名 + 子表模型code）
         * @param derivedKeys     派生字段列名（从冲突集合中排除）
         * @return 写入基准版本（CAS 的 WHERE 取值，写入版本为它加一）
         */
    Long resolveWriteVersion(Long modelId, Long dataId, LocalDateTime rowCreateTime, Long expectedVersion,
                                     Long currentVersion, Set<String> intentKeys, Set<String> derivedKeys) {

        if (Objects.equals(currentVersion, expectedVersion)) {
            return currentVersion;
        }
        if (currentVersion < expectedVersion) {
            //基线比库里还新不是并发，是前端基线错乱（重复提交/串了数据行），重放会凭空跳版本
            log.warn("业务数据基线版本超前: modelId={}, dataId={}, 基线版本={}, 当前版本={}",
                    modelId, dataId, expectedVersion, currentVersion);
            throw new ConcurrentModifyException("你的改动尚未保存，请重新加载表单后再处理");
        }
        var conflicts = changedSince(modelId, dataId, rowCreateTime, expectedVersion, intentKeys, derivedKeys);
        if (!conflicts.isEmpty()) {
            throw conflictException(modelId, dataId, expectedVersion, currentVersion, conflicts);
        }
        log.info("业务数据基线过期但改动不相交，自动重放: modelId={}, dataId={}, 基线版本={}, 当前版本={}, 提交字段={}",
                modelId, dataId, expectedVersion, currentVersion, intentKeys);
        return currentVersion;
    
    }

    /**
         * 找出「基线版本之后被别人改过、且本次提交也想改」的字段。
         *
         * <p>变化字段取自变更日志：存量数据的写入路径只有 {@link #updateDataRow} 一条
         * （{@link #save} 仅支持新增），而它每次实质变更都会落一条带版本号的日志，
         * 因此 version &gt; 基线 的日志能完整还原期间的变化。日志为空但版本已推进，
         * 说明期间每次写入都无实质变更（归一化后等值），重放是安全的。</p>
         *
         * <p>派生字段不计入冲突：它由前端联动脚本算出，两人各自算出的值本应一致；
         * 真不一致说明脚本依赖的输入字段撞了，而那个输入字段会被正常检出。</p>
         *
         * <p>子表以整表为一个冲突单位（子表模型code）：明细行 ID 已经稳定（见 {@link #saveSubRows} 的 upsert），
         * 但变更审计仍按整表记录 diff（{@link BizDataChangeDiff.SubDiff} 存的是新旧行数组），
         * 拿不到行级的变化清单来求交集，于是两人改同一子表的不同行也会判冲突。
         * 要细化到行级合并，前提是审计改为按行 ID 记录 diff。</p>
         *
         * @param modelId         数据模型ID
         * @param dataId          业务数据ID
         * @param rowCreateTime   数据行创建时间（变更日志分片路由键）
         * @param expectedVersion 提交携带的基线版本
         * @param intentKeys      本次提交的意图字段
         * @param derivedKeys     派生字段列名
         * @return 冲突字段列表（按最近一次被改的先后排列）；不相交时为空
         */
    List<ConflictField> changedSince(Long modelId, Long dataId, LocalDateTime rowCreateTime,
                                             Long expectedVersion, Set<String> intentKeys, Set<String> derivedKeys) {

        var logs = changeLogStore.listAfterVersion(modelId, dataId, rowCreateTime, expectedVersion);
        if (logs.isEmpty()) {
            return List.of();
        }
        return BizDataRowSupport.intersect(logs, userNames(logs.stream().map(SysBizDataChangeLogEntity::getCreateBy).toList()),
                intentKeys, derivedKeys);
    
    }

    /**
         * 拼可读的冲突消息：只报交集字段，不报期间全部变化字段——用户只需要知道自己撞了什么
         *
         * @param modelId         数据模型ID
         * @param dataId          业务数据ID
         * @param expectedVersion 提交携带的基线版本
         * @param currentVersion  数据行当前版本
         * @param conflicts       冲突字段列表
         * @return 待抛出的并发修改异常
         */
    ConcurrentModifyException conflictException(Long modelId, Long dataId, Long expectedVersion,
                                                        Long currentVersion, List<ConflictField> conflicts) {

        log.warn("业务数据并发修改冲突: modelId={}, dataId={}, 基线版本={}, 当前版本={}, 冲突字段={}",
                modelId, dataId, expectedVersion, currentVersion,
                conflicts.stream().map(ConflictField::fieldKey).toList());
        return new ConcurrentModifyException(BizDataRowSupport.conflictMessage(conflicts));
    
    }

    /**
         * 批量取用户姓名
         *
         * @param ids 用户ID列表（可含 null，脚本节点无登录态）
         * @return 用户ID→姓名
         */
    Map<Long, String> userNames(List<Long> ids) {

        var valid = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (valid.isEmpty()) {
            return Map.of();
        }
        return userService.getByIds(new ArrayList<>(valid), null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, SimpleSysUserDTO::getName, (a, _) -> a));
    
    }

    /**
         * 主表提交数据的白名单过滤：剔除实体审计列、租户列、子表 code 与流程标题虚拟字段，
         * 非模型字段直接报错（落库与越权校验共用，口径必须一致）；
         * 内容型字段（content_kind 非空）在此按标记做写入净化（保存即净化），使审计 diff 与落库同源
         *
         * @param data          提交数据（key=列名）
         * @param subCodes      子表模型code集合
         * @param fieldByColumn 主表字段白名单（fieldKey→字段元数据）
         * @return 过滤后的主表数据（保持提交顺序）
         */
    Map<String, Object> filterMainData(Map<String, Object> data, Set<String> subCodes,
                                               Map<String, SysBizDataModelFieldEntity> fieldByColumn) {

        var updateData = new LinkedHashMap<String, Object>();
        for (var entry : data.entrySet()) {
            var col = entry.getKey();
            if (BizDataSchemaSupport.builtinColumnKeys(BizDesignFieldConstants.MODEL_TYPE_MAIN).contains(col) || subCodes.contains(col)) {
                continue;
            }
            if (BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY.equals(col)) {
                //流程标题虚拟字段不落表（真实存储见 sys_flow_instance.title）
                continue;
            }
            if (!fieldByColumn.containsKey(col)) {
                //先给引用属性合成键定向语义，再落通用未知字段报错
                assertNotRefAttrKey(col, fieldByColumn);
                throw new ArgumentException("未知字段[" + col + "]");
            }
            var field = fieldByColumn.get(col);
            updateData.put(col, ContentSanitizer.sanitizeField(field, BizDataRowSupport.normalizeMainValue(field.getType(), entry.getValue())));
        }
        return updateData;
    
    }

    /**
         * 引用属性合成键的定向拒绝：提交键形如 {@code <OBJECT字段>$<引用字段>} 且前缀命中本模型 OBJECT(other_module) 字段时，
         * 报「引用模型不可通过本业务修改」而非通用「未知字段」。正常操作打不到这里——前端提交白名单已先丢弃合成键——
         * 能落到说明有人绕过前端直调接口试图改引用模型的数据，必须给出明确语义而非让用户对着「未知字段」排查（写入面铁律）
         *
         * @param col           非白名单提交键
         * @param fieldByColumn 主表字段白名单（fieldKey→字段元数据）
         * @throws ArgumentException col 为本模型 OBJECT 引用属性的合成键时抛出；否则不抛，交由调用方报未知字段
         */
    void assertNotRefAttrKey(String col, Map<String, SysBizDataModelFieldEntity> fieldByColumn) {

        var separatorIndex = col.indexOf(BizDesignFieldConstants.REF_ATTR_SEPARATOR);
        if (separatorIndex <= 0) {
            return;
        }
        var field = fieldByColumn.get(col.substring(0, separatorIndex));
        if (field == null || !BizDesignFieldConstants.FIELD_TYPE_OBJECT.equals(field.getType())
                || !BizDesignFieldConstants.OBJECT_SOURCE_OTHER_MODULE.equals(field.getObjectSource())) {
            return;
        }
        var refModel = db.queryable(SysBizDataModelEntity.class).whereById(field.getRefModelId()).firstOrNull();
        throw new ArgumentException("字段[" + field.getName() + "/" + col.substring(separatorIndex + 1)
                + "]是引用模型[" + (refModel == null ? String.valueOf(field.getRefModelId()) : refModel.getName())
                + "]的数据，引用模型不可通过本业务修改");
    
    }

    /**
         * 子表明细行快照防御（展示形态里的子表值应为 List&lt;Map&gt;）
         *
         * @param value 展示形态里的子表值
         * @return 明细行列表；非列表形态时返回空列表
         */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> snapshotRows(Object value) {

        if (value instanceof List<?> list) {
            return (List<Map<String, Object>>) list;
        }
        return List.of();
    
    }
}
