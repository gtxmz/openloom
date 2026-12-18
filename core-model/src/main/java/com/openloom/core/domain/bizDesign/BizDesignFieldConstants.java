package com.openloom.core.domain.bizDesign;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 业务设计内置字段常量（与前端 src/api/modules/system/bizDesign.ts 中 TABLE_TYPE_FIELDS / COMPANY_FIELDS 保持一致）
 */
public class BizDesignFieldConstants {

    private BizDesignFieldConstants() {
    }

    /**
     * 数据库字段名限制：字母开头，仅字母/数字/下划线，最长50。
     * 保存字段、建表/补列与查询白名单必须共用同一口径：校验不一致会让中文键进得了元数据却建不出列，
     * 引用查询对它静默漏报
     */
    public static final Pattern FIELD_KEY_PATTERN = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,49}");

    /**
     * 基础内置字段（系统生成且语义固定，只读展示：不可新增、不可编辑、不可删除）。
     * 与物理建列的无条件内置列口径对齐：物理表必有的列字段设计必须有一行对应，
     * 且编辑 fieldKey 会让列对应关系失效成孤儿列，故按全集拦截
     */
    public static final List<String> BASIC_FIELD_KEYS = List.of("id", "bill_no", "master_id", "comp_id",
            "create_time", "create_by", "create_ip", "update_time", "update_by", "update_ip",
            "deleted", "version", "sort_no");

    /**
     * 表类型对应的默认字段模板（不含 modelId / id，由创建时填充）
     */
    public static final Map<String, List<FieldTemplate>> TABLE_TYPE_FIELDS = Map.of(
            "BASE_ENTITY", List.of(
                    new FieldTemplate("ID", "id", "ID", null, true, true),
                    new FieldTemplate("创建时间", "create_time", "DATETIME", null, true, true),
                    new FieldTemplate("创建人", "create_by", "ID", null, false, true),
                    new FieldTemplate("创建人IP", "create_ip", "TEXT", 50, false, true),
                    new FieldTemplate("更新时间", "update_time", "DATETIME", null, false, true),
                    new FieldTemplate("更新人", "update_by", "ID", null, false, true),
                    new FieldTemplate("更新人IP", "update_ip", "TEXT", 50, false, true),
                    new FieldTemplate("删除标记", "deleted", "BOOLEAN", null, true, true)
            ),
            "RESOURCE", List.of(
                    new FieldTemplate("资源", "res_id", "ID", null, true, true)
            ),
            "VERSION", List.of(
                    new FieldTemplate("乐观锁版本号", "version", "ID", null, true, true)
            ),
            "TREE", List.of(
                    new FieldTemplate("ID", "id", "ID", null, true, true),
                    new FieldTemplate("名称", "name", "TEXT", 255, true, true),
                    new FieldTemplate("上级ID", "parent_id", "ID", null, false, true),
                    new FieldTemplate("排序", "sort", "INTEGER", null, true, true),
                    new FieldTemplate("祖籍列表", "ancestors", "TEXT", 255, false, true),
                    new FieldTemplate("是否启用", "enable", "BOOLEAN", null, true, true)
            )
    );

    /**
     * 全部表类型模板字段名并集：用于区分随表类型生效的模板字段与其他来源的永久内置字段。
     * 声明须置于 {@link #TABLE_TYPE_FIELDS} 之后（静态初始化顺序依赖）
     */
    private static final Set<String> ALL_TEMPLATE_FIELD_KEYS = TABLE_TYPE_FIELDS.values().stream()
            .flatMap(List::stream).map(FieldTemplate::fieldKey).collect(Collectors.toUnmodifiableSet());

    /**
     * 字段删除保护判定：基础内置字段与当前已勾选表类型的模板字段不可删除；
     * 模板字段在对应表类型取消勾选后释放删除；其他来源的内置字段（如历史 compId 行）不随表类型释放，仍受保护。
     *
     * @param fieldKey   数据库字段名
     * @param builtIn    字段行是否为系统内置
     * @param tableTypes 模型当前已勾选的表类型
     * @return true 表示不可删除
     */
    public static boolean isFieldDeletionProtected(String fieldKey, boolean builtIn, List<String> tableTypes) {
        if (fieldKey == null) {
            return builtIn;
        }
        if (BASIC_FIELD_KEYS.contains(fieldKey)) {
            return true;
        }
        if (tableTypes != null) {
            for (String tableType : tableTypes) {
                for (FieldTemplate template : TABLE_TYPE_FIELDS.getOrDefault(tableType, List.of())) {
                    if (template.fieldKey().equals(fieldKey)) {
                        return true;
                    }
                }
            }
        }
        return builtIn && !ALL_TEMPLATE_FIELD_KEYS.contains(fieldKey);
    }

    /**
     * 租户/公司隔离的业务额外内置字段（主表与子表均需创建）
     */
    public static final FieldTemplate COMPANY_FIELD = new FieldTemplate("公司/租户", "comp_id", "ID", null, true, true);

    /**
     * 脚本触发事件：提交前（提交流入审批/重提交前执行，可校验补全并中断回滚）
     */
    public static final String EVENT_BEFORE_SUBMIT = "beforeSubmit";
    /**
     * 脚本触发事件：任务节点（流程中的任务节点被执行时调用，data 可写随回存生效）
     */
    public static final String EVENT_TASK_NODE = "taskNode";
    /**
     * 脚本触发事件：保存后（数据实际落库后执行，旁路操作，需保证幂等；忽略异常强制开启）
     */
    public static final String EVENT_AFTER_SAVE = "afterSave";
    /**
     * 脚本触发事件固定枚举
     */
    public static final List<String> SCRIPT_EVENTS = List.of(EVENT_BEFORE_SUBMIT, EVENT_TASK_NODE, EVENT_AFTER_SAVE);

    /**
     * 视图类型（base_* 为基础视图，其余为普通视图）
     */
    public static final List<String> VIEW_TYPES = List.of("base_pc", "base_mobile", "base_all", "pc", "mobile", "all");

    /**
    * 数据模型类型
    */
    public static final String MODEL_TYPE_MAIN = "main";
    public static final String MODEL_TYPE_SUB = "sub";

    /**
     * 数据模型数据来源：物理表（默认值，历史数据空值视为物理表）
     */
    public static final String SOURCE_TYPE_TABLE = "table";
    /**
     * 数据模型数据来源：数据库视图（SELECT 由配置生成或手写，权威定义存 viewSql，模型只读）
     */
    public static final String SOURCE_TYPE_DB_VIEW = "dbView";

    /**
     * 系统平台表名前缀：导入自此前缀物理表的模型打 sysTable 只读标记（拦截口径按导入来源而非表名，手动新建 sys_ 前缀表名的模型不受限）
     */
    public static final String SYSTEM_TABLE_PREFIX = "sys_";

    /**
     * 主表到子表的关联关系枚举
     */
    public static final String MODEL_RELATION_ONE_TO_ONE = "ONE_TO_ONE";
    public static final String MODEL_RELATION_ONE_TO_MANY = "ONE_TO_MANY";
    public static final List<String> MODEL_RELATIONS = List.of(MODEL_RELATION_ONE_TO_ONE, MODEL_RELATION_ONE_TO_MANY);

    /**
     * 按模型类型无条件播种的内置字段行模板（id 与审计字段两类模型都有，子表另有明细顺序列 sort_no）。
     * 乐观锁版本号 version 不在此列：字段行由「版本」表类型模板（TABLE_TYPE_FIELDS 的 VERSION 项）按勾选播种，
     * 物理列跟随字段行存在与否建列（BizDataService.tableColumns），字段定义与实际表字段保持一致；
     * version 为可选字段行：存在则工作流办理走乐观锁 CAS 与不相交合并，缺省则按 id 直写（新增工作流不再校验勾选）。
     * 声明须置于 MODEL_TYPE_MAIN/MODEL_TYPE_SUB 之后（静态初始化顺序依赖）
     */
    public static final Map<String, List<FieldTemplate>> MODEL_TYPE_BUILTIN_FIELDS = Map.of(
            MODEL_TYPE_MAIN, List.of(
                    new FieldTemplate("ID", "id", "ID", null, true, true),
                    new FieldTemplate("创建时间", "create_time", "DATETIME", null, true, true),
                    new FieldTemplate("创建人", "create_by", "ID", null, false, true),
                    new FieldTemplate("创建人IP", "create_ip", "TEXT", 50, false, true),
                    new FieldTemplate("更新时间", "update_time", "DATETIME", null, false, true),
                    new FieldTemplate("更新人", "update_by", "ID", null, false, true),
                    new FieldTemplate("更新人IP", "update_ip", "TEXT", 50, false, true),
                    new FieldTemplate("删除标记", "deleted", "BOOLEAN", null, true, true)
            ),
            MODEL_TYPE_SUB, List.of(
                    new FieldTemplate("ID", "id", "ID", null, true, true),
                    new FieldTemplate("创建时间", "create_time", "DATETIME", null, true, true),
                    new FieldTemplate("创建人", "create_by", "ID", null, false, true),
                    new FieldTemplate("创建人IP", "create_ip", "TEXT", 50, false, true),
                    new FieldTemplate("更新时间", "update_time", "DATETIME", null, false, true),
                    new FieldTemplate("更新人", "update_by", "ID", null, false, true),
                    new FieldTemplate("更新人IP", "update_ip", "TEXT", 50, false, true),
                    new FieldTemplate("删除标记", "deleted", "BOOLEAN", null, true, true),
                    new FieldTemplate("明细行显示顺序", "sort_no", "INTEGER", null, true, true)
            )
    );

    /**
     * 按模型类型的内置列物理列名清单：内置列语义（建列、字段跳过、读写白名单、租户过滤）以此为准。
     * <p>明细行顺序列 sort_no 与主子关联列 master_id 仅属于子表：主表出现同名物理列时按普通业务列对待，
     * 不再被当作平台内置列跳过（历史问题：主表 sort_no 被无条件跳过导致结构差异报孤儿列）。
     * 单据号 bill_no 不在此列：它按字段类型 BILL_NO 识别，与列名无关。
     * 声明须置于 {@link #COMPANY_FIELD} 与 {@link #MODEL_TYPE_MAIN}/{@link #MODEL_TYPE_SUB} 之后（静态初始化顺序依赖）</p>
     */
    public static final List<String> MAIN_BUILTIN_COLUMNS = List.of("id", "create_time", "create_by", "create_ip",
            "update_time", "update_by", "update_ip", "deleted", "version", COMPANY_FIELD.fieldKey());

    /**
     * 子表内置列清单：主表全集 + 明细行顺序列 + 主子关联列
     */
    public static final List<String> SUB_BUILTIN_COLUMNS = List.of("id", "create_time", "create_by", "create_ip",
            "update_time", "update_by", "update_ip", "deleted", "version", COMPANY_FIELD.fieldKey(),
            "sort_no", "master_id");

    /**
     * 取模型类型对应的内置列物理列名清单
     *
     * @param modelType 模型类型（main/sub；空值或其他值按主表处理）
     * @return 内置列物理列名清单
     */
    public static List<String> builtinColumnsOf(String modelType) {
        return MODEL_TYPE_SUB.equals(modelType) ? SUB_BUILTIN_COLUMNS : MAIN_BUILTIN_COLUMNS;
    }

    /**
     * 字段类型（与前端 WorkflowEditor/types.ts DataModel.type 保持一致）
     */
    public static final String FIELD_TYPE_ID = "ID";
    public static final String FIELD_TYPE_TEXT = "TEXT";
    public static final String FIELD_TYPE_DECIMAL = "DECIMAL";
    public static final String FIELD_TYPE_CODE = "CODE";
    public static final String FIELD_TYPE_OBJECT = "OBJECT";

    /**
     * 数组类型（按 JSON 数组文本存储：数组(max)=LONG_TEXT、数组(1000)=STRING(1000)；
     * 读写自动序列化/反序列化，不作为纯文本处理）
     */
    public static final String FIELD_TYPE_ARRAY_MAX = "ARRAY_MAX";
    public static final String FIELD_TYPE_ARRAY_1000 = "ARRAY_1000";

    /**
     * 可加密存储的字段类型：仅字符串语义类型（文本/长文本/编码），
     * 其余类型非文本语义或参与比较/反序列化/引用回填，不开放加密
     */
    public static final List<String> ENCRYPTABLE_FIELD_TYPES = List.of(FIELD_TYPE_TEXT, "LONG_TEXT", FIELD_TYPE_CODE);

    /**
     * 是否为数组类型（写入自动序列化为 JSON 数组文本，读取自动反序列化为数组）
     *
     * @param type 字段类型
     * @return true 表示 数组(max)/数组(1000)
     */
    public static boolean isArrayType(String type) {
        return FIELD_TYPE_ARRAY_MAX.equals(type) || FIELD_TYPE_ARRAY_1000.equals(type);
    }

    /**
     * 流程标题虚拟内置字段：不落动态表列、不入 sys_biz_data_model_field，仅表单场景透出；发起流程时捕获为实例标题
     */
    public static final String FLOW_TITLE_FIELD_KEY = "flow_title";
    public static final String FLOW_TITLE_FIELD_NAME = "流程标题";

    /**
     * OBJECT 字段的数据模型来源（main=当前业务主表 / other_module=其他模块）
     */
    public static final String OBJECT_SOURCE_MAIN = "main";
    public static final String OBJECT_SOURCE_OTHER_MODULE = "other_module";

    /**
     * 引用属性合成键分隔符：运行态把 OBJECT(other_module) 引用行的属性回填为
     * {@code <OBJECT字段fieldKey>$<引用模型字段fieldKey>} 形式的合成键（BizDataService.fillObjectRefs），
     * 写入路径据此识别“试图改引用模型数据”的提交并定向拒绝。
     * 与前端 WorkflowEditor/types.ts 的 REF_ATTR_SEPARATOR 孪生，两端须同步修改；
     * FIELD_KEY_PATTERN 不允许 $，物理列名不可能与合成键冲突
     */
    public static final String REF_ATTR_SEPARATOR = "$";

    /**
     * 子流程映射整表寻址键的列位标记：{@code <子模型code>$*} 表示子表整表，
     * 两端按同名列（fieldKey 相同）交集整体搬运；子表列寻址为 {@code <子模型code>$<列fieldKey>}。
     * 与前端 WorkflowEditor/types.ts 的 WHOLE_TABLE_MARK 孪生，两端须同步修改；
     * FIELD_KEY_PATTERN 不允许 *，列位标记不可能与物理列名冲突
     */
    public static final String MAPPING_WHOLE_TABLE_MARK = "*";

    /**
     * 构建流程标题虚拟内置字段DTO（不入库，id为null；表单场景透出供拖拽绑定与发起标题捕获）
     *
     * @param modelId 数据模型ID
     * @param sort    排序号（通常取现有字段最大sort+1）
     * @return 流程标题字段DTO
     */
    public static SysBizDataModelFieldDTO flowTitleField(Long modelId, int sort) {
        var dto = new SysBizDataModelFieldDTO();
        dto.setModelId(modelId);
        dto.setName(FLOW_TITLE_FIELD_NAME);
        dto.setFieldKey(FLOW_TITLE_FIELD_KEY);
        dto.setType(FIELD_TYPE_TEXT);
        dto.setRequired(false);
        dto.setBuiltIn(true);
        dto.setSort(sort);
        return dto;
    }

    /**
         * 内置字段模板
         */
        public record FieldTemplate(String name, String fieldKey, String type, Integer length, boolean required,
                                    boolean builtIn) {
    }
}
