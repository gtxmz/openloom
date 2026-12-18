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

/**
 * {@code BizDataService} 拆分后的内部数据载体（原内部类/record 原样迁出）。
 */
class BizDataTypes {

    /**
         * 冲突字段：fieldKey 用于与提交意图求交集，name/operator/time 用于拼可读的冲突消息
         *
         * @param fieldKey 字段key（主表列名或子表模型code）
         * @param name     字段展示名
         * @param operator 最近一次改动它的变更人
         * @param time     最近一次改动时间
         */
    record ConflictField(String fieldKey, String name, String operator, LocalDateTime time) {
    }

    /**
         * 筛选列的值绑定信息
         *
         * @param kind  列值绑定类型
         * @param label 字段显示名（转换失败时报告可读字段名）
         */
    record FilterBinding(BizFieldValueConverter.BindingKind kind, String label) {
    }

    /**
         * 业务数据入库结果
         *
         * @param instanceId 流程实例ID（未发起流程时为null）
         * @param flowRelId  流程关联记录ID（未发起流程时为null）
         * @param billNo     单据号（模型无单据号字段时为null）
         */
    record SaveOutcome(Long instanceId, Long flowRelId, String billNo) {
    }

    /**
         * 明细行对齐结果
         *
         * @param matchedRows 与提交数组等长，元素是该位置命中的现行行；null 表示按新行插入
         * @param removalIds  提交里不再出现、需要逻辑删除的现行行 ID
         */
    record SubRowAlignment(List<Map<String, Object>> matchedRows, List<Long> removalIds) {
    }

    /**
         * 映射同步上下文（目标模型/白名单/查询客户端/源包/映射）
         *
         * @param targetModel   目标主表模型
         * @param fieldByColumn 目标主表字段白名单（fieldKey→字段元数据）
         * @param builtins      目标模型实际拥有的内置列集合
         * @param client        查询客户端
         * @param source        源数据包
         * @param typeBySub     目标子表映射列类型表（子模型code→字段key→字段类型）
         * @param tableName     目标物理表名
         * @param ip            操作人IP
         * @param mapping       过滤后的映射（目标侧寻址键→源侧寻址键）
         */
    record MappingSyncCtx(SysBizDataModelEntity targetModel,
                                  Map<String, SysBizDataModelFieldEntity> fieldByColumn, Set<String> builtins,
                                  EasyQueryClient client, DynamicDatabase database, DataBag source,
                                  Map<String, Map<String, String>> typeBySub, String tableName, String ip,
                                  Map<String, String> mapping) {
    }

    /**
         * 映射读写的数据包：主表行（按ID直查口径，数组列已反序列化）与相关子表模型/现行行
         *
         * @param model     主表模型
         * @param mainRow   主表行；不存在时为 null
         * @param subModels 子表模型（code→模型）
         * @param subRows   子表现行行（code→按 sort_no 序的行，数组列已反序列化）
         */
    record DataBag(SysBizDataModelEntity model, Map<String, Object> mainRow,
                           List<SysBizDataModelEntity> subModels,
                           Map<String, List<Map<String, Object>>> subRows) {
    }

    /**
         * 工作流定义JSON结构（对齐前端 WorkflowEditor/types.ts 的 WorkflowDefinition）
         */
    @Data
    static class WorkflowDefinition {
        private List<WorkflowNode> nodes;
        private List<WorkflowEdge> edges;
    }

    @Data
    static class WorkflowNode {
        private String id;
        private String type;
        private Map<String, Object> properties;
    }

    @Data
    static class WorkflowEdge {
        private String sourceNodeId;
        private String targetNodeId;
    }
}
