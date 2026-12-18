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
import static com.openloom.core.service.impl.bizData.BizDataFilterSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataRowSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataBillSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataTypes.*;

/**
 * {@code BizDataService} 拆分协作类：SchemaSupport 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataSchemaSupport {

    @Inject
    private IBizModelService bizModelService;
    @Inject
    private BizModelMetaService modelMetaService;

    /**
         * 模型code（物理表名）限制：小写字母开头，仅小写字母/数字/下划线
         */
    static final Pattern TABLE_NAME_PATTERN = Pattern.compile("[a-z][a-z0-9_]{0,30}");

    /**
         * 租户/公司隔离业务的租户列名（与 COMPANY_FIELD.fieldKey 一致）
         */
    static final String COMPANY_COLUMN = BizDesignFieldConstants.COMPANY_FIELD.fieldKey();

    /**
         * 子表关联主表的列名（子表模型创建时自动生成）
         */
    static final String SUB_MASTER_COLUMN = "master_id";

    /**
         * 子表明细行显示顺序列名（服务端按提交数组下标维护，不接受前端传值）。
         * <p>明细保存改为保留行 ID 的 upsert 后，行 ID 不再随提交顺序重排，
         * 「插到中间的行」只能靠这一列表达位置，否则回显时新行永远排到末尾。</p>
         */
    static final String SUB_SORT_COLUMN = "sort_no";

    /**
         * 字段试算令牌请求头：提交时服务端重算并与此前试算值比对，不一致要求用户确认
         */
    static final String CALC_TRIAL_HEADER = "X-Calc-Trial";

    /**
         * 试算差异确认令牌请求头：携带即表示用户已确认按本次重算值提交（最多确认一次）
         */
    static final String CALC_CONFIRM_HEADER = "X-Calc-Confirm";

    /**
         * 审计列物理列名 → 实体属性名：内置列清单按物理列名存放，审计列建列前需还原为属性名再走 NameConversion 推导
         */
    static final Map<String, String> AUDIT_COLUMN_PROPERTIES = Map.of(
            "create_time", Entity.Fields.createTime,
            "create_by", Entity.Fields.createBy,
            "create_ip", Entity.Fields.createIp,
            "update_time", Entity.Fields.updateTime,
            "update_by", Entity.Fields.updateBy,
            "update_ip", Entity.Fields.updateIp);

    /**
         * 单据号列名（主模型创建时自动生成的内置字段 fieldKey）
         */
    static final String BILL_NO_COLUMN = "bill_no";

    /**
         * 并发冲突消息里的变更时间格式（精确到分钟即可，秒对用户没有意义）
         */
    static final DateTimeFormatter CONFLICT_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    static final String SOURCE_VIEW = "view";

    static final String SOURCE_AUTO = "auto";

    /**
         * 移动设备标识（新增/流程编辑表单按设备取开始节点视图：移动端优先移动视图，为空回落PC视图）
         */
    static final String DEVICE_MOBILE = "mobile";

    /**
         * 流程伪字段：流程状态（回填列名与筛选字段名一致，取该数据最新一条流程实例）
         */
    static final String FLOW_FIELD_STATE = BizQueryConstants.FLOW_FIELD_STATE;

    /**
         * 流程伪字段：当前节点
         */
    static final String FLOW_FIELD_CURRENT_NODE = BizQueryConstants.FLOW_FIELD_CURRENT_NODE;

    /**
         * 流程伪字段筛选反查的实例数上限（超过视为条件过宽无法筛选，防 in 列表过大）
         */
    static final int FLOW_FILTER_MAX_IDS = 5000;

    /**
         * 流程伪字段筛选无匹配时的兑底ID（不可能命中的业务数据ID，保证返回空页）
         */
    static final List<Long> FLOW_NO_MATCH_IDS = List.of(-1L);

    /**
         * 字段库内去重值查询返回上限（供查询下拉选项，防大表全表去重拖垮内存/网络）
         */
    static final int SEARCH_OPTIONS_MAX = 500;

    /**
         * 子流程映射同步的版本冲突重试次数（重试仍冲突时：重同步抛出回退、回写告警不阻断）
         */
    static final int MAPPING_CONFLICT_RETRY = 3;

    /**
         * 模板实体自带的列 + 服务端管理的内置列（模型字段中同名列不参与建表/写入）。
         * <p>按模型类型取清单：sort_no/master_id 仅子表属于内置列，主表出现同名物理列按普通业务列对待
         * （历史问题：主表 sort_no 被无条件跳过，导致模型不建列而物理表有列，结构差异恒报孤儿列）。</p>
         * <p>含继承自 {@link IBizDataService#IBizDataService.VERSION_COLUMN} 的版本号列：前端不随业务数据提交它，
         * 基线版本走 FlowOperateDTO.version 单独传递。含 comp_id/master_id：服务端注入与关联维护，业务字段不参与写入。</p>
         * <p>不做静态常量：类加载期 easy-query 运行时未必就绪，审计列名每次调用时按 NameConversion 现场推导</p>
         *
         * @param modelType 模型类型（main/sub）
         * @return 内置列物理列名集合
         */
    static Set<String> builtinColumnKeys(@NonNull String modelType) {

        return BizDataSchemaSupport.builtinColumnKeys(modelType, DynamicTableFacade::columnName);
    
    }

    /**
         * 以给定的列名推导函数构建指定模型类型的内置列集合：清单为物理列名，
         * 仅审计列经「物理列名→属性名→推导函数」还原（其余列名无属性对应，恒等）
         * <p>推导函数显式传入、不依赖数据源运行时，纯函数形态供单元测试直接验证集合构成</p>
         *
         * @param modelType 模型类型（main/sub）
         * @param toColumn  属性名→物理列名的推导函数
         * @return 内置列物理列名集合
         */
    static Set<String> builtinColumnKeys(@NonNull String modelType, @NonNull UnaryOperator<String> toColumn) {

        var columns = new HashSet<String>();
        for (var key : BizDesignFieldConstants.builtinColumnsOf(modelType)) {
            columns.add(toColumn.apply(AUDIT_COLUMN_PROPERTIES.getOrDefault(key, key)));
        }
        return Set.copyOf(columns);
    
    }

    /**
         * 有专属物理列定义的内置列（id/审计/deleted/version，子表另加明细行顺序列）：
         * tableColumns 据此把列交给内置分支建列；comp_id/master_id 无专属定义，按字段行转换（与业务字段同源）。
         * <p>与内置列语义集合分离：语义集合决定读写/过滤口径，本集合只决定建列定义来源，两者不得互相代替</p>
         *
         * @param modelType 模型类型（main/sub）
         * @return 有专属建列定义的内置列物理列名集合
         */
    static Set<String> dedicatedBuiltinColumns(@NonNull String modelType) {

        var columns = new HashSet<String>();
        columns.add(Entity.Fields.id);
        columns.add(Entity.Fields.deleted);
        columns.add(IBizDataService.VERSION_COLUMN);
        for (var property : AUDIT_COLUMN_PROPERTIES.values()) {
            columns.add(columnName(property));
        }
        if (BizDesignFieldConstants.MODEL_TYPE_SUB.equals(modelType)) {
            columns.add(SUB_SORT_COLUMN);
        }
        return columns;
    
    }

    /**
         * 模型实际拥有的内置列集合（字段行 ∩ 平台内置列名）：建列/过滤/写入均以此为准。
         * <p>字段行是内置列存在性的单一事实来源：自建模型创建时无条件播种内置全集，行为与历史一致；
         * 导入/sysTable 等以物理结构为准的模型，字段行缺哪列哪列就不存在——读过滤、写入、建列全部跳过，
         * 避免「表里没有 deleted 却按 deleted=false 过滤」这类列不存在的错误。id 为主键恒在，不经本集合判定</p>
         *
         * @param modelType 模型类型（main/sub）
         * @param fields    模型字段行全集
         * @return 实际存在的内置列物理列名集合
         */
    static Set<String> builtinColumnsOf(@NonNull String modelType, List<SysBizDataModelFieldEntity> fields) {

        var builtins = new HashSet<>(BizDataSchemaSupport.builtinColumnKeys(modelType));
        builtins.retainAll(fields.stream().map(SysBizDataModelFieldEntity::getFieldKey).collect(Collectors.toSet()));
        return builtins;
    
    }

    /**
         * 主表模型字段白名单（fieldKey→字段元数据）：内置列/租户列由服务端维护，不参与提交写入与映射同步；
         * 读时计算字段（C3）无物理列，同样不进入写入白名单
         *
         * @param fields 模型字段行全集
         * @return 字段白名单（同字段key重复时取先出现者）
         */
    static Map<String, SysBizDataModelFieldEntity> mainFieldColumns(List<SysBizDataModelFieldEntity> fields) {

        var builtins = BizDataSchemaSupport.builtinColumnKeys(BizDesignFieldConstants.MODEL_TYPE_MAIN);
        return fields.stream()
                .filter(f -> !builtins.contains(f.getFieldKey()))
                .filter(f -> !BizDataSchemaSupport.isReadTimeCalcField(f))
                .collect(Collectors.toMap(SysBizDataModelFieldEntity::getFieldKey, f -> f, (a, _) -> a));
    
    }

    /**
         * 内置列可空性跟随字段行：字段行 required 为真时追加 NOT NULL；字段行缺失时用兜底值（与自建模型播种口径一致）
         *
         * @param column   列定义
         * @param fields   模型字段行全集
         * @param fieldKey 内置列字段键
         * @param fallback 字段行缺失时的兜底必填值
         * @return 按可空性处理后的列定义
         */
    static DynamicColumn requiredIf(DynamicColumn column, List<SysBizDataModelFieldEntity> fields,
                                            String fieldKey, boolean fallback) {

        if (BizDataSchemaSupport.builtinRequired(fields, fieldKey, fallback)) {
            column.notNull();
        }
        return column;
    
    }

    /**
         * 取内置列字段行的必填声明
         *
         * @param fields   模型字段行全集
         * @param fieldKey 内置列字段键
         * @param fallback 字段行缺失时的兜底值
         * @return 是否必填
         */
    static boolean builtinRequired(List<SysBizDataModelFieldEntity> fields, String fieldKey, boolean fallback) {

        for (var field : fields) {
            if (fieldKey.equals(field.getFieldKey())) {
                return Boolean.TRUE.equals(field.getRequired());
            }
        }
        return fallback;
    
    }

    /**
         * 内置列长度行驱动：取字段行声明的长度，字段行缺失或未声明长度时回退兜底值
         *
         * @param fields   模型字段行全集
         * @param fieldKey 内置列字段键（create_ip/update_ip）
         * @param fallback 字段行缺失或未声明长度时的兜底长度（与历史硬编码值一致）
         * @return 内置列物理长度
         */
    static int builtinLength(List<SysBizDataModelFieldEntity> fields, String fieldKey, int fallback) {

        for (var field : fields) {
            if (fieldKey.equals(field.getFieldKey()) && field.getLength() != null) {
                return field.getLength();
            }
        }
        return fallback;
    
    }

    /**
         * bizDesign 字段类型 → 语义列类型（对齐 BizDesignFieldConstants 的类型体系）
         *
         * @param field 模型字段实体
         * @return 对应的语义列定义，required 字段追加非空约束与补列默认值，列注释取字段描述、未填回退字段名称
         * @throws ArgumentException 字段类型不在支持范围时抛出
         */
    DynamicColumn toColumn(SysBizDataModelFieldEntity field) {

        var len = field.getLength();
        var fieldKey = field.getFieldKey();
        //加密列：列长按加密方式的密文膨胀上界换算（AES base64 上界、Token 6×明文码点数），超方言 varchar 上限由 DynamicDatabase 自动降长文本
        var encryptType = EncryptType.from(field.getEncryptType());
        var column = switch (field.getType() == null ? "" : field.getType()) {
            case "TEXT" -> DynamicColumn.of(fieldKey, DynamicColumnKind.STRING)
                    .length(FieldEncryptor.columnLength(len == null ? 255 : len, encryptType));
            case "LONG_TEXT", "ARRAY_MAX" -> DynamicColumn.of(fieldKey, DynamicColumnKind.LONG_TEXT);
            case "CODE" -> DynamicColumn.of(fieldKey, DynamicColumnKind.STRING)
                    .length(FieldEncryptor.columnLength(len == null ? 100 : Math.min(len, 500), encryptType));
            case "BILL_NO" -> DynamicColumn.of(fieldKey, DynamicColumnKind.STRING).length(64);
            case "INTEGER" -> DynamicColumn.of(fieldKey, DynamicColumnKind.INT);
            case "DECIMAL" -> {
                //兼容旧数据：scale 列上线前 length 存的是小数位、精度固定 18；新版 length=总长度、scale=小数位
                var precision = field.getScale() != null && len != null ? Math.clamp(len, 1, 38) : 18;
                var scale = field.getScale() != null ? field.getScale() : (len == null ? 2 : Math.clamp(len, 0, 6));
                yield DynamicColumn.of(fieldKey, DynamicColumnKind.DECIMAL).length(precision).scale(scale);
            }
            case "DATE" -> DynamicColumn.of(fieldKey, DynamicColumnKind.DATE);
            case "TIME" -> DynamicColumn.of(fieldKey, DynamicColumnKind.TIME);
            case "DATETIME" -> DynamicColumn.of(fieldKey, DynamicColumnKind.DATETIME);
            case "BOOLEAN" -> DynamicColumn.of(fieldKey, DynamicColumnKind.BOOLEAN);
            case "ID", "OBJECT" -> DynamicColumn.of(fieldKey, DynamicColumnKind.ID);
            case "ARRAY_1000" -> DynamicColumn.of(fieldKey, DynamicColumnKind.STRING).length(1000);
            default -> throw new ArgumentException("不支持的模型字段类型[" + field.getType() + "]");
        };
        //加密列声明长度为最小容量（密文膨胀上界口径）：物理容量 ≥ 声明即视为对齐，历史更大声明承载过的列不报差异
        if (encryptType.encrypted() && column.getKind() == DynamicColumnKind.STRING) {
            column.capacityAtLeast();
        }
        //列注释取字段描述、未填回退字段名称：系统播种与表导入的字段行描述常为空，注释缺失影响表结构可读性
        column.comment(StringUtils.isNotEmpty(field.getDescription()) ? field.getDescription() : field.getName());
        if (!Boolean.TRUE.equals(field.getRequired())) {
            return column;
        }
        //必填列补 DEFAULT：有存量行的表追加无默认值的 NOT NULL 列在 H2/PG/Oracle 等方言下直接报错；
        //字符串/数值给安全字面量，长文本/日期时间/布尔的方言默认值分歧大不加 DEFAULT（表有数据时补列报错，可感知）
        switch (field.getType() == null ? "" : field.getType()) {
            case "TEXT", "CODE" -> column.defaultValue("''");
            case "INTEGER", "DECIMAL", "ID" -> column.defaultValue("0");
        }
        return column.notNull();
    
    }

    /**
         * 读取 Clob 全文为字符串
         *
         * @param clob Clob 对象
         * @return 字符串内容
         * @throws BusinessException JDBC 读取失败时抛出
         */
    static String clobToString(Clob clob) {

        try {
            return clob.getSubString(1, (int) clob.length());
        } catch (SQLException e) {
            throw new BusinessException(500, "大文本列读取失败: " + e.getMessage());
        }
    
    }

    /**
         * 数值列值安全转 Long（ID 列跨数据库返回类型不一）
         *
         * @param value 列值
         * @return Long 值；为空或非数值时返回 null
         */
    Long toLong(Object value) {

        return value instanceof Number number ? number.longValue() : null;
    
    }

    /**
         * 子表模型映射（code→模型）
         *
         * @param subModels 子表模型列表
         * @return code→模型映射（code 重复时取先出现者）
         */
    static Map<String, SysBizDataModelEntity> subModelByCode(List<SysBizDataModelEntity> subModels) {

        return subModels.stream().collect(Collectors.toMap(SysBizDataModelEntity::getCode, s -> s, (a, _) -> a));
    
    }

    /**
         * 子表字段白名单映射（code→字段白名单）
         *
         * @param subModels 子表模型列表
         * @return code→字段白名单映射
         */
    Map<String, Map<String, SysBizDataModelFieldEntity>> subFieldColumnsByCode(List<SysBizDataModelEntity> subModels) {

        var map = new LinkedHashMap<String, Map<String, SysBizDataModelFieldEntity>>();
        for (var sub : subModels) {
            map.put(sub.getCode(), subFieldColumns(sub));
        }
        return map;
    
    }

    /**
         * 子表模型字段白名单（fieldKey→字段元数据，剔除内置列/租户列/关联主表列，均由服务端维护，不参与前端写入与数据变更记录）
         *
         * @param sub 子表模型
         * @return 字段白名单
         */
    Map<String, SysBizDataModelFieldEntity> subFieldColumns(SysBizDataModelEntity sub) {

        var map = new LinkedHashMap<String, SysBizDataModelFieldEntity>();
        for (var f : getModelFields(sub.getId())) {
            if (!BizDataSchemaSupport.builtinColumnKeys(sub.getModelType()).contains(f.getFieldKey())) {
                map.put(f.getFieldKey(), f);
            }
        }
        return map;
    
    }

    /**
         * 子表明细对比串：行按字段白名单裁剪，每格按字段类型归一化后整体序列化（行顺序敏感）
         *
         * @param fieldByColumn 子表字段白名单
         * @param rows          明细行
         * @return 对比串
         */
    static String subRowsKey(Map<String, SysBizDataModelFieldEntity> fieldByColumn,
                                     List<Map<String, Object>> rows) {

        var keyRows = new ArrayList<Map<String, String>>(rows.size());
        for (var row : rows) {
            var item = new LinkedHashMap<String, String>();
            for (var fieldEntry : fieldByColumn.entrySet()) {
                item.put(fieldEntry.getKey(), BizValueKeys.normalizedKey(fieldEntry.getValue().getType(), row.get(fieldEntry.getKey())));
            }
            keyRows.add(item);
        }
        return JsonUtils.serialize(keyRows);
    
    }

    /**
         * 子表明细行裁剪到子模型字段列（剔除内置列/租户列/关联列与组件内部字段），作为变更详情展示值
         *
         * @param fieldByColumn 子表字段白名单
         * @param rows          明细行
         * @return 裁剪后的行列表
         */
    static List<Map<String, Object>> trimmedSubRows(Map<String, SysBizDataModelFieldEntity> fieldByColumn,
                                                            List<Map<String, Object>> rows) {

        var trimmed = new ArrayList<Map<String, Object>>(rows.size());
        for (var row : rows) {
            var item = new LinkedHashMap<String, Object>();
            for (var fieldEntry : fieldByColumn.entrySet()) {
                item.put(fieldEntry.getKey(), BizValueKeys.displayValue(fieldEntry.getValue().getType(), row.get(fieldEntry.getKey())));
            }
            trimmed.add(item);
        }
        return trimmed;
    
    }

    /**
         * 汇总允许筛选/排序的列
         *
         * @param model  数据模型（内置列按模型类型取清单）
         * @param fields 模型字段列表
         * @return 业务字段列 + 内置列的白名单集合
         */
    Set<String> allowColumns(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields) {

        //读时计算字段（C3）不落库、无物理列：不进入筛选/排序/聚合白名单
        var columns = fields.stream()
                .filter(f -> !BizDataSchemaSupport.isReadTimeCalcField(f))
                .map(SysBizDataModelFieldEntity::getFieldKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        columns.addAll(BizDataSchemaSupport.builtinColumnKeys(model.getModelType()));
        return columns;
    
    }

    /**
         * 是否为读时计算字段（C3：展示型计算，不落库，禁止参与筛选/排序/导出）
         *
         * @param field 字段行
         * @return true=读时计算字段
         */
    static boolean isReadTimeCalcField(SysBizDataModelFieldEntity field) {

        return BizDataRowSupport.isCalcField(field) && "READ_TIME".equalsIgnoreCase(field.getCalcStorage());
    
    }

    /**
         * 列名合法性校验（格式 + 白名单，防注入兜底）
         *
         * @param column       待校验的列名
         * @param allowColumns 允许的列白名单
         * @return 校验通过的列名（原样返回）
         */
    String checkColumn(String column, Set<String> allowColumns) {

        AssertUtils.isTrue(column != null && FIELD_KEY_PATTERN.matcher(column).matches() && allowColumns.contains(column),
                "非法字段[" + column + "]");
        return column;
    
    }

    static boolean isDbView(SysBizDataModelEntity model) {

        return BizDesignFieldConstants.SOURCE_TYPE_DB_VIEW.equals(model.getSourceType());
    
    }

    /**
         * 判定模型是否为外部只读数据源模型（storageType=EXTERNAL；空值视为LOCAL）
         *
         * @param model 数据模型实体
         * @return true=外部只读模型（不建表、只读、读走外部连接池）
         */
    static boolean isExternal(SysBizDataModelEntity model) {

        return BizQueryConstants.STORAGE_EXTERNAL.equals(model.getStorageType());
    
    }

    /**
         * 断言模型允许写入业务数据：数据库视图模型只读（union 视图本身不可更新，且视图模型不播种
         * deleted/审计列，写入语义无从落地）；外部只读模型同样只读（数据不在平台库，写入无处落地），
         * 必须在应用层显式报错，不能等数据库抛"视图不可更新"或静默写坏外部库
         *
         * @param model  目标数据模型
         * @param action 操作名，用于错误文案（如"新增数据"/"修改数据"/"保存明细"）
         * @throws ArgumentException 模型来源为数据库视图或存储类型为外部只读时抛出
         */
    static void assertModelWritable(SysBizDataModelEntity model, String action) {

        AssertUtils.isFalse(BizDataSchemaSupport.isDbView(model), "数据库视图模型[" + model.getName() + "]为只读，不支持" + action);
        AssertUtils.isFalse(BizDataSchemaSupport.isExternal(model),
                "外部只读模型[" + model.getName() + "]不支持写入（" + action + "）");
    
    }

    /**
         * 是否为文本语义字段类型：空串在这些列上是有意义的值，不做 null 归一
         *
         * @param type 字段类型
         * @return true 表示文本语义类型
         */
    static boolean isTextSemanticType(String type) {

        return switch (type) {
            case BizDesignFieldConstants.FIELD_TYPE_TEXT, "LONG_TEXT", "CODE", "BILL_NO" -> true;
            default -> false;
        };
    
    }

    /**
         * 是否为不落库的嵌套结构值（OBJECT 字段的表单值是 {id,label}；数组类型值由调用方先序列化，不走本判定）
         *
         * @param value 原始值
         * @return true 表示嵌套结构
         */
    static boolean isNestedValue(Object value) {

        return value instanceof Map || value instanceof List;
    
    }

    /**
         * 按 code 定位子表模型
         *
         * @param subModels 子表模型列表
         * @param code      子表模型code
         * @return 子表模型；不存在时 null
         */
    static SysBizDataModelEntity subModelOf(List<SysBizDataModelEntity> subModels, String code) {

        for (var sub : subModels) {
            if (sub.getCode().equals(code)) {
                return sub;
            }
        }
        return null;
    
    }

    SysBizDataModelEntity getModel(Long modelId) {

        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        return meta.getModel();
    
    }

    /**
         * 加载模型字段列表
         *
         * @param modelId 数据模型ID
         * @return 按 sort 升序的字段列表
         */
    List<SysBizDataModelFieldEntity> getModelFields(Long modelId) {

        var meta = modelMetaService.getMeta(modelId);
        return meta == null ? List.of() : meta.getFields();
    
    }

    /**
         * 物理表名 = 模型code（用户在数据模型中配置的表名原样落地）
         * 全局唯一与系统表冲突由保存模型时的校验保证
         *
         * @param model 数据模型
         * @return 物理表名，code 不合法时报错
         */
    String getTableName(SysBizDataModelEntity model) {

        AssertUtils.isTrue(model.getCode() != null && TABLE_NAME_PATTERN.matcher(model.getCode()).matches(),
                "模型表名[" + model.getCode() + "]不合法");
        return model.getCode();
    
    }

    /**
         * 判断业务是否租户/公司隔离
         *
         * @param model 数据模型
         * @return true=查询/写入需追加租户列过滤
         */
    boolean isCrossCompany(SysBizDataModelEntity model) {

        var business = bizModelService.getBusinessById(model.getBusinessId());
        return business != null && Boolean.TRUE.equals(business.getCrossCompany());
    
    }

    /**
         * 归一模型存储类型：空值按 LOCAL 输出，避免前端对不同版本数据做空值分支
         *
         * @param model 数据模型（可为 null，业务无主模型时）
         * @return LOCAL 或 EXTERNAL
         */
    static String storageTypeOf(SysBizDataModelEntity model) {

        return model != null && BizDataSchemaSupport.isExternal(model)
                ? BizQueryConstants.STORAGE_EXTERNAL : BizQueryConstants.STORAGE_LOCAL;
    
    }
}
