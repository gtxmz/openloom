package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.bizCalc.BizCalcConfig;
import com.openloom.core.domain.flow.FieldPermEvaluator;
import com.openloom.core.domain.flow.definition.FlowRefScanner;
import com.openloom.core.domain.flow.definition.FlowRefScanner.FlowRefSignals;
import com.openloom.core.domain.flow.definition.FlowRefScanner.RefSource;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.regex.Pattern;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignTypes.*;

/**
 * {@code BizDesignService} 拆分后的包内静态工具与常量宿主（基础类型与表达式工具，无状态，不参与事务与容器编排）。
 */
final class BizDesignSupport {
    private BizDesignSupport() {}

    /**
         * 根容器标识（order 中代表页面根组件列表，与前端 viewOverride.ts 保持一致）
         */
    static final String OVERRIDE_ROOT_ID = "__root__";

    /**
         * 索引名限制：字母开头，仅字母/数字/下划线（MySQL 索引名上限 64 字符）
         */
    static final Pattern INDEX_NAME_PATTERN = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,62}");

    /**
         * 单表索引数量上限：索引会拖慢写入，超出这个量级说明该重新审视查询而不是继续加索引
         */
    static final int MAX_INDEX_COUNT = 20;

    /**
         * 单个索引的列数上限（组合索引列数过多基本用不上，且占用索引键长度）
         */
    static final int MAX_INDEX_COLUMN_COUNT = 8;

    /**
         * 视图名限制：字母或下划线开头，仅字母/数字/下划线，最长50（code 拼进建视图 DDL，必须可被方言引用）
         */
    static final Pattern VIEW_CODE_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,49}");

    /**
         * 手写视图 SELECT 的轻量文本校验：去注释后必须以 select/with 开头（\\b 防止 selectx 这类前缀误判）
         */
    static final Pattern VIEW_SELECT_PATTERN = Pattern.compile("(?is)\\A\\s*(select|with)\\b");

    /**
         * 外部数据源标识符限制：对象名/主键列名会拼进 SQL，必须字母开头且只含字母/数字/下划线/美元符，最长64
         */
    static final Pattern EXTERNAL_IDENTIFIER_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_$]{0,63}$");

    // ===================== 模型 / 字段引用查询 =====================

    /**
     * 表级引用：视图组件的数据模型ID直接指向本表
     */
    static final String REF_TYPE_MODEL_BIND = "组件直接绑定";

    /**
         * 表级引用：子表类组件（动态行/卡片列表）以整表方式绑定本表（modelFieldId 承载本表模型ID）
         */
    static final String REF_TYPE_SUB_TABLE_BIND = "子表整表绑定";

    /**
         * 表级引用：视图中的对象字段以本表为数据来源（含跨模块引用）
         */
    static final String REF_TYPE_OBJECT_REF = "对象字段引用";

    /**
         * 表级引用：同业务视图，且视图中出现了本表的字段名
         */
    static final String REF_TYPE_SAME_BUSINESS = "同业务视图";

    /**
         * 字段级引用：组件的所属字段ID精确指向本字段
         */
    static final String REF_TYPE_FIELD_ID = "字段ID精确绑定";

    /**
         * 字段级引用：视图中出现了同名字段名，需人工复核
         */
    static final String REF_TYPE_FIELD_KEY = "字段名匹配";

    /**
         * 工作流引用：人工节点的审批人取自本表字段（精确ID命中，可直接采信）
         */
    static final String REF_TYPE_FLOW_FIELD_ID = "流程节点绑定字段";

    /**
         * 工作流引用：字段权限规则或其生效条件引用了本字段名（改名会让规则静默失效）
         */
    static final String REF_TYPE_FLOW_FIELD_PERM = "流程字段权限引用";

    /**
         * 工作流引用：发起/审批节点的表单字段里出现了本字段名（改名会让表单少一列）
         */
    static final String REF_TYPE_FLOW_FORM_FIELD = "流程表单字段引用";

    /**
         * 工作流引用：子流程节点的参数映射里出现了本字段名（改名会让映射失效）
         */
    static final String REF_TYPE_FLOW_MAPPING = "流程子流程参数映射";

    /**
         * 工作流引用：条件分支的表达式文本里出现了本字段名（词边界匹配，可信度最低）
         */
    static final String REF_TYPE_FLOW_EXPRESSION = "流程条件表达式（文本匹配）";

    /**
         * 引用来源：视图
         */
    static final String REF_KIND_VIEW = "view";

    /**
         * 引用来源：工作流
         */
    static final String REF_KIND_WORKFLOW = "workflow";

    /**
         * 工作流按字段名匹配时的统一免责说明：流程绑定的是业务而非模型，同名不代表同字段
         */
    static final String FLOW_NAME_MATCH_CAVEAT = "（同业务流程按字段名匹配，也可能是同名的其他表字段，请人工复核）";

    /**
         * 子表类组件类型：只能绑定一对多明细表整表或数组类型字段（与前端 modelTypeMapping.ts 的规则表孪生，两端须同步修改）
         */
    static final Set<String> SUB_TABLE_COMPONENT_TYPES = Set.of("dynamicRows", "cardList");

    /**
         * 字段名不指向模型字段的组件类型：其 field 是数据项键等非模型语义（如循环容器的数据项字段），
         * 自身及整棵子树的字段名都不参与「必须绑定模型字段」校验。
         * 与前端 fieldSourceValidation.ts 的 FIELD_NAME_FREE_TYPES 孪生，两端须同步修改
         */
    static final Set<String> FIELD_NAME_FREE_COMPONENT_TYPES = Set.of("loopContainer");

    /**
         * 子流程配置问题在运行期的共同后果（各警告文案共用尾巴）
         */
    static final String SUBPROCESS_FAIL_HINT = "，运行期触发将失败并回退到上游节点";

    /**
         * 四档字段权限合法取值（与 {@link FieldPermEvaluator} 常量一致，用于发布期识别非法枚举）
         */
    static final Set<String> VALID_FIELD_PERMS = Set.of(
            FieldPermEvaluator.PERM_REQUIRED, FieldPermEvaluator.PERM_EDITABLE,
            FieldPermEvaluator.PERM_READONLY, FieldPermEvaluator.PERM_HIDDEN);

    /**
         * 归一模型存储类型：空视为 LOCAL，仅放行 LOCAL/EXTERNAL
         *
         * @param storageType 请求或库中的存储类型
         * @return 归一后的存储类型（恒非空）
         * @throws ArgumentException 存储类型不在枚举内时抛出
         */
    static String normalizeStorageType(@Nullable String storageType) {

        if (StringUtils.isEmpty(storageType)) {
            return BizQueryConstants.STORAGE_LOCAL;
        }
        var normalized = storageType.trim().toUpperCase(Locale.ROOT);
        AssertUtils.isTrue(BizQueryConstants.STORAGE_LOCAL.equals(normalized)
                        || BizQueryConstants.STORAGE_EXTERNAL.equals(normalized),
                "存储类型只支持 LOCAL（平台库）或 EXTERNAL（外部只读数据源）");
        return normalized;
    
    }

    /**
         * 类型是否属于 ID 族（ID/OBJECT 物理承载同列，互转是配置态能力）
         *
         * @param type 业务字段类型
         * @return true=ID 或 OBJECT
         */
    static boolean isIdOrObjectType(String type) {

        return FIELD_TYPE_ID.equals(type) || FIELD_TYPE_OBJECT.equals(type);
    
    }

    /**
         * 导入时平台内置列的字段行模板（键为列名小写），按模型类型取清单：
         * 主表 = 主表内置模板 + 版本号/公司/单据号；子表 = 子表内置模板（含明细顺序列）+ 版本号/公司/主表关联列。
         * <p>sort_no/master_id 仅子表、bill_no 仅主表：主表出现 sort_no 等同名物理列按普通业务列导入，
         * 子表也不把 bill_no 当单据号，避免列名撞车把业务列误判为平台内置列</p>
         * <p>模板口径与 BizDataService.tableColumns 的物理建列定义一致，保证导入字段行与平台内置列同源</p>
         *
         * @param modelType 模型类型（main/sub；空值按主表处理）
         * @return 列名小写 → 字段模板
         */
    static Map<String, FieldTemplate> importBuiltinTemplates(String modelType) {

        var baseType = MODEL_TYPE_SUB.equals(modelType) ? MODEL_TYPE_SUB : MODEL_TYPE_MAIN;
        var templates = new LinkedHashMap<String, FieldTemplate>();
        for (FieldTemplate template : MODEL_TYPE_BUILTIN_FIELDS.get(baseType)) {
            templates.put(template.fieldKey(), template);
        }
        templates.put("version", new FieldTemplate("乐观锁版本号", "version", "ID", null, true, true));
        templates.put(COMPANY_FIELD.fieldKey(), COMPANY_FIELD);
        if (MODEL_TYPE_SUB.equals(baseType)) {
            templates.put("master_id", new FieldTemplate("主表", "master_id", "OBJECT", null, true, true));
        } else {
            templates.put("bill_no", new FieldTemplate("单据号", "bill_no", "BILL_NO", null, true, true));
        }
        return Map.copyOf(templates);
    
    }

    /**
         * 截断超长文本到指定长度（列名/列注释超出字段列容量时防插入失败）
         *
         * @param text      原文本，可为 null
         * @param maxLength 最大长度
         * @return 截断后的文本；null 原样返回
         */
    @Nullable
    static String truncated(@Nullable String text, int maxLength) {

        return text == null || text.length() <= maxLength ? text : text.substring(0, maxLength);
    
    }

    /**
         * 解析字段行上的计算配置文本（空/非法返回空配置，交由保存期校验逐项报错）
         *
         * @param raw calcConfig 原文
         * @return 计算配置对象（恒非 null）
         */
    static BizCalcConfig parseCalcConfig(String raw) {

        var config = StringUtils.isEmpty(raw) ? null : JsonUtils.<BizCalcConfig>deserialize(raw, BizCalcConfig.class);
        return config == null ? new BizCalcConfig() : config;
    
    }

    static boolean isDbView(SysBizDataModelEntity model) {

        return SOURCE_TYPE_DB_VIEW.equals(model.getSourceType());
    
    }

    /**
         * 手写视图 SELECT 的轻量文本校验：去注释后必须以 select/with 开头且不含分号（单条语句）
         * <p>项目无 SQL 解析器，语义正确性与是否暴露敏感列由配置者负责；
         * 列含 id 与类型可映射在同步建视图后按实际列清单校验，不满足即报错并删除刚建的视图</p>
         *
         * @param viewSql 手写 SELECT
         * @throws ArgumentException 文本不合规时抛出
         */
    static void assertHandwrittenSelectSql(String viewSql) {

        var compact = viewSql.replaceAll("--[^\\n]*", " ").replaceAll("/\\*[\\s\\S]*?\\*/", " ").trim();
        AssertUtils.isTrue(VIEW_SELECT_PATTERN.matcher(compact).find(), "手写 SQL 必须以 SELECT 或 WITH 开头");
        AssertUtils.isFalse(compact.contains(";"), "手写 SQL 只能是单条语句，不允许包含分号");
    
    }

    /**
         * 视图模型的配置列定义（按列名小写索引）；手写态 viewConfig 为空时返回空映射
         *
         * @param model 视图模型
         * @return 列名小写 → 配置列定义
         */
    static Map<String, ViewColumn> viewConfigColumns(SysBizDataModelEntity model) {

        var config = model.getViewConfig();
        if (config == null || config.getColumns() == null) {
            return Map.of();
        }
        var map = new LinkedHashMap<String, ViewColumn>();
        for (var column : config.getColumns()) {
            if (column != null && StringUtils.isNotEmpty(column.getName())) {
                map.put(column.getName().toLowerCase(), column);
            }
        }
        return map;
    
    }

    /**
         * 子表字段在子流程映射中的寻址键
         *
         * @param model    字段所属模型
         * @param fieldKey 字段名
         * @return 「子模型code$字段名」合成键；模型非子表或缺 code 时返回 null（无合成形态）
         */
    static @Nullable String compositeKeyOf(SysBizDataModelEntity model, String fieldKey) {

        if (!MODEL_TYPE_SUB.equals(model.getModelType()) || StringUtils.isEmpty(model.getCode())) {
            return null;
        }
        return model.getCode() + REF_ATTR_SEPARATOR + fieldKey;
    
    }

    /**
         * 反向表行归并成与旧实现同一个信号类型，判定逻辑因此可以完全共用
         */
    static RefSignalScanner.RefSignals toSignals(List<SysBizViewRefEntity> rows) {

        var modelIds = new HashSet<String>();
        var fieldIds = new HashSet<String>();
        var fieldKeys = new HashSet<String>();
        for (var row : rows) {
            switch (row.getRefKind()) {
                case SysBizViewRefEntity.KIND_MODEL_ID -> modelIds.add(row.getRefValue());
                case SysBizViewRefEntity.KIND_FIELD_ID -> fieldIds.add(row.getRefValue());
                default -> fieldKeys.add(row.getRefValue());
            }
        }
        return new RefSignalScanner.RefSignals(modelIds, fieldIds, fieldKeys);
    
    }

    /**
         * 引用方式的可信度序（越小越高）：精确ID绑定 > 结构性引用（对象字段/字段权限规则）> 按名字匹配 > 表达式文本匹配。
         * 跨视图/工作流统一编号，聚合多版本判定时同级取最高版本
         */
    static int refTypeRank(String refType) {

        return switch (refType) {
            case REF_TYPE_MODEL_BIND, REF_TYPE_SUB_TABLE_BIND, REF_TYPE_FIELD_ID, REF_TYPE_FLOW_FIELD_ID -> 0;
            case REF_TYPE_OBJECT_REF, REF_TYPE_FIELD_KEY, REF_TYPE_FLOW_FIELD_PERM -> 1;
            case REF_TYPE_SAME_BUSINESS, REF_TYPE_FLOW_FORM_FIELD -> 2;
            case REF_TYPE_FLOW_MAPPING -> 3;
            case REF_TYPE_FLOW_EXPRESSION -> 4;
            default -> Integer.MAX_VALUE;
        };
    
    }

    /**
         * 比对键：视图ID + 引用方式 + 命中明细 + 命中版本 + 草稿标记
         * <p>业务名与模块名不进键：两条路径共用 {@link BizDesignRefScanService#fillBusinessAndModule}，而比对时它还没被调用，两边都是空。
         * 版本聚合已进入结论（覆盖全部历史版本快照），不进键会让比对把「同结论不同版本」误报成漏报/多报</p>
         */
    static Set<String> refKeys(List<ModelRefViewDTO> list) {

        var keys = new LinkedHashSet<String>();
        list.forEach(dto -> keys.add("视图" + dto.getViewId() + "[" + dto.getViewName() + "] "
                + dto.getRefType() + " / " + dto.getRefDetail()
                + " / 版本" + dto.getVersions() + (Boolean.TRUE.equals(dto.getDraftHit()) ? " / 草稿" : "")));
        return keys;
    
    }

    /**
         * 反向表行归并成与旧实现同一个信号类型，判定逻辑因此可以完全共用
         * <p>EXPRESSION 档的行存的是表达式里的标识符 token，还原成 RefHit 后
         * {@code expressionHits} 的词边界匹配对单标识符 token 的结论与对原表达式完全一致。</p>
         */
    static FlowRefSignals toWorkflowSignals(List<SysBizWorkflowRefEntity> rows) {

        var hits = new ArrayList<FlowRefScanner.RefHit>();
        for (var row : rows) {
            hits.add(new FlowRefScanner.RefHit(RefSource.valueOf(row.getRefKind()), row.getRefValue(),
                    row.getRefDetail() == null ? "" : row.getRefDetail()));
        }
        return new FlowRefSignals(List.copyOf(hits));
    
    }

    /**
         * 指定来源下命中目标集合的信号值（排序后返回，保证明细稳定便于比对）
         */
    static List<String> hitsOf(FlowRefSignals signals, RefSource source, Set<String> targets) {

        return signals.values(source).stream().filter(targets::contains).sorted().toList();
    
    }

    /**
         * 引用明细里的字段展示名：子流程映射的合成键展示为「子模型code.字段名」，与界面的列展示口径一致
         *
         * @param value 信号原值
         * @return 展示文本
         */
    static String displayFieldRef(String value) {

        return value.replace(REF_ATTR_SEPARATOR, ".");
    
    }

    /**
         * 命中值所在的节点名（去重保序）
         */
    static String nodesOf(FlowRefSignals signals, RefSource source, List<String> values) {

        var nodes = new LinkedHashSet<String>();
        values.forEach(value -> nodes.addAll(signals.nodes(source, value)));
        return String.join("、", nodes);
    
    }

    /**
         * 条件表达式按词边界匹配目标字段名
         * <p>明细里只报字段名与节点名而不报表达式原文：原文可能很长，且管理员要的是「哪个节点用到了这个字段」</p>
         * <p>一条表达式命中的字段名要全部收齐，不能命中第一个就停：表级查询的目标集有几十个字段名，
         * {@code "amount > 0 && qty < 10"} 只报 amount 就会漏掉 qty，而漏报正是本查询要防的后果</p>
         */
    static ExpressionHits expressionHits(FlowRefSignals signals, Set<String> targets) {

        var keys = new TreeSet<String>();
        var nodes = new LinkedHashSet<String>();
        for (var hit : signals.hits()) {
            if (hit.source() != RefSource.EXPRESSION) {
                continue;
            }
            var matched = false;
            for (var key : targets) {
                if (FlowRefScanner.expressionReferences(hit.value(), key)) {
                    keys.add(key);
                    matched = true;
                }
            }
            if (matched) {
                nodes.add(hit.node());
            }
        }
        return new ExpressionHits(List.copyOf(keys), List.copyOf(nodes));
    
    }

    /**
         * 账号列表统一转大写（账号匹配忽略大小写）
         *
         * @param accounts 账号列表（可为null）
         * @return 大写账号集合
         */
    static Set<String> upperAll(@Nullable Collection<String> accounts) {

        if (accounts == null) {
            return Set.of();
        }
        var result = new LinkedHashSet<String>();
        for (var account : accounts) {
            if (StringUtils.isNotEmpty(account)) {
                result.add(account.trim().toUpperCase());
            }
        }
        return result;
    
    }

    /**
         * 宽松转型Map（内部工具，避免层层强转）
         */
    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Map<?, ?> map) {

        return (Map<String, Object>) map;
    
    }

    /**
         * 宽松转型Map（cloneValue等Object返回值场景）
         */
    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Object value) {

        return (Map<String, Object>) value;
    
    }
}
