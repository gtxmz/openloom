package com.openloom.core.domain.bizQuery;

import java.util.Set;

/**
 * 业务查询方案与查询脚本常量。
 * <p>实体以字符串存储类型值，取值统一登记在此，避免散落的裸字符串。</p>
 */
public final class BizQueryConstants {
    /**
     * 读场景：列表分页（R1/R7/R8）
     */
    public static final String SCENE_LIST = "LIST";
    /**
     * 读场景：按唯一标识批量取数（R3）
     */
    public static final String SCENE_BY_IDS = "BY_IDS";
    /**
     * 读场景：选择器/下拉（R4）
     */
    public static final String SCENE_LOOKUP = "LOOKUP";
    /**
     * 读场景：聚合统计（R6）
     */
    public static final String SCENE_AGGREGATE = "AGGREGATE";
    /**
     * 读场景：数据导出（不分页，取全量并按上限拦截）
     */
    public static final String SCENE_EXPORT = "EXPORT";

    /**
     * 查询方式：模型直查
     */
    public static final String MODE_MODEL = "MODEL";
    /**
     * 查询方式：脚本取数
     */
    public static final String MODE_SCRIPT = "SCRIPT";
    /**
     * 查询方式：钩子加工（仅列表/关联列表）
     */
    public static final String MODE_HOOK = "HOOK";

    /**
     * 脚本类型：分页查询
     */
    public static final String SCRIPT_QUERY_PAGE = "QUERY_PAGE";
    /**
     * 脚本类型：按标识批量查询
     */
    public static final String SCRIPT_QUERY_BY_IDS = "QUERY_BY_IDS";
    /**
     * 脚本类型：选择器查询
     */
    public static final String SCRIPT_LOOKUP = "LOOKUP";
    /**
     * 脚本类型：聚合查询
     */
    public static final String SCRIPT_AGGREGATE = "AGGREGATE";
    /**
     * 脚本类型：查询前钩子
     */
    public static final String SCRIPT_HOOK_BEFORE = "HOOK_BEFORE";
    /**
     * 脚本类型：查询后钩子
     */
    public static final String SCRIPT_HOOK_AFTER = "HOOK_AFTER";
    /**
     * 脚本类型：字段计算
     */
    public static final String SCRIPT_CALC = "CALC";
    /**
     * 脚本类型：数据导出（不分页，一次返回最终数据行）
     */
    public static final String SCRIPT_EXPORT = "EXPORT";

    /**
     * 脚本状态：草稿
     */
    public static final String STATUS_DRAFT = "DRAFT";
    /**
     * 脚本状态：已发布
     */
    public static final String STATUS_PUBLISHED = "PUBLISHED";
    /**
     * 脚本状态：已停用
     */
    public static final String STATUS_DISABLED = "DISABLED";

    /**
     * 分页策略：服务端分页（脚本自行处理分页与总数）
     */
    public static final String PAGING_SERVER = "SERVER";
    /**
     * 分页策略：内存分页（平台取数后切页）
     */
    public static final String PAGING_MEMORY = "MEMORY";

    /**
     * 计算方式：公式
     */
    public static final String CALC_FORMULA = "FORMULA";
    /**
     * 计算方式：关联取值
     */
    public static final String CALC_LOOKUP = "LOOKUP";
    /**
     * 计算方式：外部取值
     */
    public static final String CALC_EXTERNAL = "EXTERNAL";
    /**
     * 计算方式：脚本
     */
    public static final String CALC_SCRIPT = "SCRIPT";

    /**
     * 计算存储：物化落库（C2）
     */
    public static final String CALC_STORAGE_MATERIALIZED = "MATERIALIZED";
    /**
     * 计算存储：读时展示（C3）
     */
    public static final String CALC_STORAGE_READ_TIME = "READ_TIME";

    /**
     * 模型存储：平台库
     */
    public static final String STORAGE_LOCAL = "LOCAL";
    /**
     * 模型存储：外部只读数据源
     */
    public static final String STORAGE_EXTERNAL = "EXTERNAL";

    /**
     * 能力声明键：过滤
     */
    public static final String CAP_FILTER = "filter";
    /**
     * 能力声明键：排序
     */
    public static final String CAP_SORT = "sort";
    /**
     * 能力声明键：精确总数
     */
    public static final String CAP_EXACT_TOTAL = "exactTotal";
    /**
     * 能力声明键：导出
     */
    public static final String CAP_EXPORT = "export";
    /**
     * 能力声明键：关键字搜索
     */
    public static final String CAP_KEYWORD = "keyword";

    /**
     * 选项数据格式：平面（下拉/单选/复选/穿梭框）
     */
    public static final String OPTION_FORMAT_FLAT = "FLAT";
    /**
     * 选项数据格式：层级（树形/级联）
     */
    public static final String OPTION_FORMAT_TREE = "TREE";

    /**
     * 选项加载方式：关键字分页
     */
    public static final String LOAD_MODE_PAGED = "PAGED";
    /**
     * 选项加载方式：一次全量
     */
    public static final String LOAD_MODE_FULL = "FULL";
    /**
     * 选项加载方式：按父节点逐级
     */
    public static final String LOAD_MODE_LAZY = "LAZY";

    /**
     * 总数语义：精确
     */
    public static final String TOTAL_EXACT = "EXACT";
    /**
     * 总数语义：估算
     */
    public static final String TOTAL_ESTIMATED = "ESTIMATED";
    /**
     * 总数语义：未知
     */
    public static final String TOTAL_UNKNOWN = "UNKNOWN";

    /**
     * 内存分页默认最大行数
     */
    public static final int DEFAULT_MEM_MAX_ROWS = 1000;
    /**
     * 内存分页全局硬上限
     */
    public static final int HARD_MAX_ROWS = 10000;
    /**
     * 选择器单页行数上限（超出按上限截断，防止选择器被当作全量导出通道）
     */
    public static final int LOOKUP_MAX_PAGE_SIZE = 100;
    /**
     * 选择器全量/逐级单次返回上限（超限报错，不截断）
     */
    public static final int LOOKUP_FULL_MAX_ROWS = 1000;
    /**
     * 按标识批量取数的单次分片大小
     */
    public static final int IDS_CHUNK = 500;
    /**
     * 逐级加载祖先链补齐的最大回溯层数（超出停止上溯并告警）
     */
    public static final int LOOKUP_ANCESTOR_MAX_DEPTH = 10;
    /**
     * 动态表内置排序列（选项全量/逐级取数优先按它排序）
     */
    public static final String SORT_COLUMN = "sort_no";

    /**
     * 脚本可见行中隐藏的内置列（内部状态列，不向查询脚本暴露）
     */
    public static final Set<String> READ_HIDDEN_COLUMNS = Set.of(
            "deleted", "comp_id", "version", "sort_no", "create_ip", "update_ip");

    /**
     * 流程过滤/展示伪字段：流程状态（非模型列，由平台按流程实例回填）
     */
    public static final String FLOW_FIELD_STATE = "flowState";
    /**
     * 流程过滤/展示伪字段：当前节点名称（非模型列，由平台按流程实例回填）
     */
    public static final String FLOW_FIELD_CURRENT_NODE = "flowCurrentNodeNames";

    /**
     * 后处理管线追加的非模型合成列（投影时保留，避免钩子结果集丢弃流程/人名/标题展示列）
     */
    public static final Set<String> PIPELINE_SYNTHETIC_COLUMNS = Set.of(
            "createByName", "updateByName", FLOW_FIELD_STATE, FLOW_FIELD_CURRENT_NODE, "flow_title");

    /**
     * 计算留痕阶段：试算
     */
    public static final String STAGE_TRIAL = "TRIAL";
    /**
     * 计算留痕阶段：提交
     */
    public static final String STAGE_SUBMIT = "SUBMIT";
    /**
     * 计算留痕阶段：流程暂存
     */
    public static final String STAGE_TASK_SAVE = "TASK_SAVE";
    /**
     * 计算留痕阶段：审批回存
     */
    public static final String STAGE_APPLY = "APPLY";
    /**
     * 计算留痕阶段：导入
     */
    public static final String STAGE_IMPORT = "IMPORT";
    /**
     * 计算留痕阶段：显式重算
     */
    public static final String STAGE_RECALC = "RECALC";

    /**
     * 计算状态：成功
     */
    public static final String CALC_STATUS_SUCCESS = "SUCCESS";
    /**
     * 计算状态：失败
     */
    public static final String CALC_STATUS_FAILED = "FAILED";

    /**
     * 查询失败/能力不满足错误码
     */
    public static final int ERR_QUERY_DENIED = 609;
    /**
     * 内存分页触顶错误码
     */
    public static final int ERR_MEMORY_OVERFLOW = 610;
    /**
     * 计算差异待确认错误码
     */
    public static final int ERR_CALC_DIFF = 611;

    private BizQueryConstants() {
    }
}
