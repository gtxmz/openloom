package com.openloom.common.constant;

/**
 * 如果对应多租户数据请不要以sys_开头
 */
public class CacheKey {
    public static final String WORK_ID = "sys_work_id:";
    public static final String SYSADMIN = "sys_cache:sys_admin";
    public static final String SYSADMIN_TAG = "sys_cache:sys_admin:tag";
    public static final String SYSADMIN_LIST = "sys_cache:sys_admin:list";
    public static final String API_CLIENT = "cache:api_client";
    public static final String API_CLIENT_TAG = "cache:api_client:tag";
    public static final String API_CLIENT_ALL = "cache:api_client:all";
    public static final String API_CLIENT_DTO_ALL = "cache:api_client_dto:all";
    public static final String API_CONFIG = "cache:api_config";
    public static final String API_CONFIG_TAG = "cache:api_config:tag";
    public static final String API_CONFIG_ALL = "cache:api_config:all";
    public static final String API_CONFIG_DTO_ALL = "cache:api_config_dto:all";
    public static final String COMPANY = "sys_cache:company";
    public static final String COMPANY_DEFAULT = "sys_cache:company:default";
    public static final String COMPANY_TAG = "sys_cache:company:tag";
    public static final String COMPANY_DOMAIN = "sys_cache:company_domain";
    public static final String COMPANY_LIST = "sys_cache:company_list";
    public static final String DEPT_SIMPLE_TREE = "cache:dept_simple_tree";
    public static final String DEPT_TAG ="cache:dept:tag";
    public static final String POST_SIMPLE_TREE = "cache:post_simple_tree";
    public static final String POST_TAG = "cache:post:tag";
    public static final String DY_API_TAG = "sys_cache:dy_api:tag";
    public static final String DY_API_ID = "sys_cache:dy_api:id";
    public static final String DY_API_PATH = "sys_cache:dy_api_path";
    public static final String USER = "cache:user";
    public static final String USER_TAG = "cache:user:tag";
    public static final String USER_WITH_DELETED = "cache:user_with_deleted";
    public static final String USER_IS_ADMIN = "cache:user_is_admin";
    public static final String USER_IS_SUPER_ADMIN = "cache:user_is_super_admin";
    public static final String TASK = "sys_cache:task";
    public static final String TASK_BUILTIN_LAST_RUN = "sys_cache:task:builtin:last_run:";//内置任务上次运行时间，后拼任务名
    public static final String FILE = "sys_cache:file";
    public static final String NOTICE_UNREAD_COUNT = "cache:notice_unread_count:";
    public static final String NOTICE_UNREAD_VERSION = "cache:notice_unread_version";
    public static final String URGENT_NOTICE = "cache:urgent_notice:";
    public static final String DYNAMIC_PAGE_TAG = "sys_cache:dynamic_page:tag";
    public static final String DYNAMIC_PAGE_ID = "sys_cache:dynamic_page:id";
    public static final String DYNAMIC_PAGE_SCHEMA = "sys_cache:dynamic_page_schema";//动态页面schema是跨租户的，所以要sys开头
    public static final String DICT = "cache:dict:";
    /**
     * 字典按主键缓存前缀：与按编码缓存分属不同键空间，避免纯数字编码（如 "123"）与主键撞键
     */
    public static final String DICT_BY_ID = "cache:dict:id:";
    /**
     * 字典按编码缓存前缀：与按主键缓存分属不同键空间
     */
    public static final String DICT_BY_CODE = "cache:dict:code:";
    /**
     * 字典全量列表缓存键：独立于 ID/编码两个键空间，避免编码 "all" 与列表缓存互相污染
     */
    public static final String DICT_ALL = "cache:dict:all:list";
    public static final String DICT_TAG = "cache:dict:tag";
    public static final String DICT_ITEM = "cache:dict_item:";
    public static final String DICT_ITEM_TAG = "cache:dict_item:tag";
    public static final String MENU = "sys_cache:menu:";
    public static final String MENU_TAG = "cache:menu:tag";
    public static final String PERM_MENU = "sys_cache:perm_menu:";//用户菜单权限查询结果的缓存，后面会拼接用户ID和平台，用户ID全局唯一故以sys开头避免拼公司ID
    public static final String PERM_VERSION = "sys_cache:perm_version";//全局权限版本号，权限数据有变更时更新，用于判断各登录用户信息中的权限快照是否过期
    public static final String BIZ_MODEL = "sys_cache:biz_model:";
    /**
     * 全量业务模块列表缓存（模块已取消层级，平铺返回）
     */
    public static final String BIZ_MODULE_ALL = "sys_cache:biz_module:all";
    public static final String BIZ_MODEL_TAG = "sys_cache:biz_model:tag";
    public static final String BUSINESS = "sys_cache:business:list:";
    public static final String BUSINESS_BY_ID = "sys_cache:business:id:";
    public static final String BUSINESS_TAG = "sys_cache:business:tag";
    public static final String BIZ_MODEL_LIST = "sys_cache:biz_model:list:";
    public static final String BIZ_MODEL_LIST_TAG = "sys_cache:biz_model:list:tag";
    /**
     * 全量数据模型列表缓存（无参接口静态key；模型变更时随 BIZ_MODEL_LIST_TAG 一同失效）
     */
    public static final String BIZ_MODEL_LIST_ALL = "sys_cache:biz_model:list:all";
    public static final String BIZ_MODEL_FIELD_LIST = "sys_cache:biz_model_field:list:";
    public static final String BIZ_MODEL_FIELD_LIST_TAG = "sys_cache:biz_model_field:list:tag";
    /**
     * 模型元数据聚合缓存（后拼接模型ID）：一次取齐模型行+字段行+子模型行，供引擎数据链读取
     */
    public static final String BIZ_MODEL_META = "sys_cache:biz_model:meta:";
    /**
     * 主模型元数据聚合缓存（后拼接业务ID）
     */
    public static final String BIZ_MODEL_META_BY_BUSINESS = "sys_cache:biz_model:meta:business:";
    public static final String BIZ_VIEW = "sys_cache:biz_view:";
    public static final String BIZ_VIEW_TAG = "sys_cache:biz_view:tag";
    public static final String BIZ_SCHEMA = "sys_cache:biz_view:schema:";
    public static final String BIZ_SCHEMA_TAG = "sys_cache:biz_view:schema:tag";
    public static final String BIZ_SCRIPT = "sys_cache:biz_script:";
    public static final String BIZ_SCRIPT_TAG = "sys_cache:biz_script:tag";
    public static final String BIZ_WORKFLOW = "sys_cache:biz_workflow:";
    public static final String BIZ_WORKFLOW_TAG = "sys_cache:biz_workflow:tag";
    /**
     * 打印模板缓存（后拼模板ID）
     */
    public static final String BIZ_PRINT_TEMPLATE = "sys_cache:biz_print_template:";
    /**
     * 打印模板缓存tag（模板增删改时失效）
     */
    public static final String BIZ_PRINT_TEMPLATE_TAG = "sys_cache:biz_print_template:tag";
    /**
     * 打印模板绑定关系缓存（后拼refType:refId）
     */
    public static final String BIZ_PRINT_TEMPLATE_REF = "sys_cache:biz_print_template_ref:";
    /**
     * 权限导出任务记录（后拼任务ID；任务归属个人但导出为全局互斥操作，跨租户统一用sys_前缀）
     */
    public static final String PERM_EXPORT_TASK = "sys_cache:perm_export_task:";
    /**
     * 权限导出全局运行标记（值=运行中任务ID，保证同一时刻仅一个导出任务）
     */
    public static final String PERM_EXPORT_RUNNING = "sys_cache:perm_export_running";
    /**
     * 权限导出最近结束任务标记（值=最近结束的任务ID，短TTL；供运行标记移除后仍能回显终态与失败原因）
     */
    public static final String PERM_EXPORT_LAST = "sys_cache:perm_export_last";
    /**
     * 业务导出任务快照（后拼任务ID；任务归属个人但导出为全局互斥操作，跨租户统一用sys_前缀）
     */
    public static final String BIZ_EXPORT_TASK = "sys_cache:biz_export_task:";
    /**
     * 业务数据新增提交幂等结果（后拼前端 requestId；短TTL，重复提交直接返回首次结果）
     */
    public static final String BIZ_DATA_SAVE_IDEM = "sys_cache:biz_data:save:idem:";
    /**
     * 业务导出全局运行标记（值=运行中任务ID，保证同一时刻仅一个业务导出任务）
     */
    public static final String BIZ_EXPORT_RUNNING = "sys_cache:biz_export_running";
    /**
     * 进程日志导出任务进度快照（后拼任务ID）
     */
    public static final String LOG_FILE_EXPORT_TASK = "sys_cache:log_file_export:task:";
    /**
     * 进程日志导出全局运行标记（值=运行中任务ID）
     */
    public static final String LOG_FILE_EXPORT_RUNNING = "sys_cache:log_file_export:running";
    /**
     * 进程日志导出内部拉流一次性令牌（后拼随机令牌）
     */
    public static final String LOG_FILE_EXPORT_TOKEN = "sys_cache:log_file_export:token:";
    /**
     * 动态数据源节点间准备/回滚一次性令牌（后拼随机令牌）
     */
    public static final String DY_DATASOURCE_SYNC_TOKEN = "sys_cache:dy_datasource:sync_token:";
    /**
     * AI模型缓存（后拼模型ID）
     */
    public static final String AI_MODEL = "cache:ai_model:";
    /**
     * AI模型缓存tag（模型增删改时失效）
     */
    public static final String AI_MODEL_TAG = "cache:ai_model:tag";
    /**
     * AI知识库缓存（后拼知识库ID）
     */
    public static final String AI_KB = "cache:ai_kb:";
    /**
     * AI知识库缓存tag（知识库增删改时失效）
     */
    public static final String AI_KB_TAG = "cache:ai_kb:tag";
    /**
     * AI应用缓存（后拼应用ID）
     */
    public static final String AI_APP = "cache:ai_app:";
    /**
     * AI应用缓存tag（应用增删改、发布状态变化时失效）
     */
    public static final String AI_APP_TAG = "cache:ai_app:tag";
    /**
     * AI知识库文档缓存tag（文档增删改时失效）
     */
    public static final String AI_DOC_TAG = "cache:ai_kb_doc:tag";
    /**
     * 动态页面与AI应用绑定关系校验结果（后拼页面ID；动态页面schema是跨租户的，所以sys开头）
     */
    public static final String AI_PAGE_APP = "sys_cache:ai_page_app:";
    public static final String AI_PAGE_APP_TAG = "sys_cache:ai_page_app:tag";

    /**
     * 业务查询方案缓存（后拼模型ID:场景）：方案增删改时按 tag 整体失效
     */
    public static final String QUERY_PLAN_MODEL_SCENE = "sys_cache:biz_query_plan:model_scene:";
    public static final String QUERY_PLAN_TAG = "sys_cache:biz_query_plan:tag";
    /**
     * 查询脚本已发布版本缓存（后拼脚本ID）
     */
    public static final String QUERY_SCRIPT_PUBLISHED = "sys_cache:biz_query_script:published:";
    public static final String QUERY_SCRIPT_TAG = "sys_cache:biz_query_script:tag";
    /**
     * 字段计算定义缓存（后拼模型ID）
     */
    public static final String CALC_DEF_MODEL = "sys_cache:biz_calc_def:model:";
    public static final String CALC_DEF_TAG = "sys_cache:biz_calc_def:tag";
    /**
     * 字段试算快照缓存（后拼试算令牌）：提交时按快照比对试算值与重算值
     */
    public static final String CALC_TRIAL = "sys_cache:biz_calc_trial:";
    /**
     * 业务分页总数短缓存（后拼条件指纹）：同条件翻页时 30 秒内复用 count，避免每页重复计数
     */
    public static final String BIZ_PAGE_COUNT = "sys_cache:biz_page_count:";

    /**
     * 外部只读模型数据源配置缓存（后拼模型ID）：外部源增删改时按 tag 整体失效
     */
    public static final String BIZ_EXT_SOURCE_MODEL = "sys_cache:biz_ext_source:model:";
    /**
     * 外部只读模型数据源配置缓存 tag（外部源增删改时失效）
     */
    public static final String BIZ_EXT_SOURCE_TAG = "sys_cache:biz_ext_source:tag";

    /**
     * 配置同步短时令牌（后拼令牌串）：正式区凭据校验通过后签发，仅用于随后的预检与执行请求
     */
    public static final String CONFIG_SYNC_TOKEN = "sys_cache:config_sync:token:";

    /**
     * 配置同步令牌校验失败计数（后拼来源IP）：连续失败超过阈值时记告警，用于识别令牌爆破/窃用
     */
    public static final String CONFIG_SYNC_TOKEN_FAIL = "sys_cache:config_sync:token_fail:";

    /**
     * 配置同步：测试区侧缓存的正式区同步令牌（后拼 操作者ID:目标环境ID），预检签发、执行复用，
     * 避免执行时用同一动态码二次认证（动态码窗口仅约 90 秒）
     */
    public static final String CONFIG_SYNC_REMOTE_TOKEN = "sys_cache:config_sync:remote_token:";

    /**
     * 系统监控节点最新快照（后拼节点ID）：集群模式下各节点每分钟写入，带TTL自动过期，节点下线即从列表消失
     */
    public static final String MONITOR_SNAPSHOT = "sys_monitor:snap:";

    /**
     * 系统监控实时趋势缓冲（后拼节点ID）：集群模式下各节点追加最近30分钟的采样点，带TTL自动过期
     */
    public static final String MONITOR_TREND = "sys_monitor:trend:";

    /**
     * 系统监控转发指标快照（后拼节点ID）：集群模式下各节点定期上报本节点 leader 转发指标，带TTL自动过期
     */
    public static final String MONITOR_FORWARD = "sys_monitor:forward:";

    /**
     * 在线组件缓存tag（保存草稿、发布、启停、删除、恢复版本时整体失效）
     */
    public static final String ONLINE_COMP_TAG = "sys_cache:online_comp:tag";
    /**
     * 在线组件物料清单缓存（设计器与运行时共用，组件跨租户）
     */
    public static final String ONLINE_COMP_MATERIALS = "sys_cache:online_comp:materials";
    /**
     * 在线组件已发布产物缓存（后拼组件编码:平台，运行时高频调用）
     */
    public static final String ONLINE_COMP_ARTIFACT = "sys_cache:online_comp:artifact";

    /**
     * 数据库客户端数据源授权缓存（后拼用户ID）：授权保存时按 tag 整体失效
     */
    public static final String DBCLIENT_GRANT = "cache:dbclient_grant:";
    /**
     * 数据库客户端数据源授权缓存 tag（保存授权时失效）
     */
    public static final String DBCLIENT_GRANT_TAG = "cache:dbclient_grant:tag";

    /**
     * MCP 服务缓存（后拼服务键）：服务增删改、启停时按 tag 整体失效
     */
    public static final String MCP_SERVER_KEY = "sys_cache:mcp_server:key:";
    /**
     * MCP 服务缓存 tag（服务、密钥绑定变更时失效）
     */
    public static final String MCP_SERVER_TAG = "sys_cache:mcp_server:tag";
    /**
     * MCP 工具清单缓存（后拼服务键）：工具与动态接口发布状态变化时按 tag 整体失效
     */
    public static final String MCP_TOOL_LIST = "sys_cache:mcp_tool:list:";
    /**
     * MCP 工具清单缓存 tag（工具挂载、动态接口发布变更时失效）
     */
    public static final String MCP_TOOL_TAG = "sys_cache:mcp_tool:tag";
    /**
     * MCP 密钥缓存（后拼密钥凭据）：端点鉴权热路径，密钥增删改时按 tag 整体失效
     */
    public static final String MCP_KEY_ACCESS = "sys_cache:mcp_key:access:";
    /**
     * MCP 密钥授权工具清单缓存（后拼密钥ID与服务ID）：授权变更、工具删除时按 tag 整体失效
     */
    public static final String MCP_KEY_TOOL = "sys_cache:mcp_key:tool:";
    /**
     * MCP 密钥缓存 tag（密钥增删改、授权变更、工具删除时失效）
     */
    public static final String MCP_KEY_TAG = "sys_cache:mcp_key:tag";
    /**
     * MCP 在线会话缓存（后拼服务键:会话ID）：每次请求续期，超时自动消失。
     * 非 sys_ 前缀，写入/查询会自动拼接租户ID，实现租户间会话隔离与管理端按租户过滤
     */
    public static final String MCP_SESSION = "mcp_session:";
    /**
     * 企业微信应用缓存 key 前缀（后拼 all / 应用名称 / default）
     */
    public static final String WORKWX_APPINFO = "workwx_appinfo:";
    /**
     * 企业微信应用缓存失效 tag（新增、修改、删除时整体失效）
     */
    public static final String WORKWX_APPINFO_TAG = "workwx_appinfo";
}
