package com.openloom.common.constant;

/**
 * 同步锁的键值，如果对应多租户数据请不要以sys_开头
 */
public class LockKey {
    //数据库客户端任务提交（按任务ID锁定，防双击重复提交）
    public static final String DBCLIENT_TASK_SUBMIT = "lock:dbclient_task:submit:";
    //数据源审批流配置保存（按数据源connKey锁定，保证一个数据源只有一条配置）
    public static final String DBCLIENT_DS_APPROVAL_EDIT = "sys_lock:dbclient_ds_approval:edit:";
    //数据源授权保存（按角色ID锁定，保证一个角色对一个数据源只有一条授权）
    public static final String DBCLIENT_GRANT_EDIT = "sys_lock:dbclient_grant:edit:";
    //新增或修改公司
    public static final String COMPANY_EDIT = "sys_lock:company:edit";
    //修改定时任务
    public static final String TIMED_TASK_EDIT = "sys_lock:timed_task:edit";
    //新增、修改、删除用户
    public static final String USER_EDIT = "lock:user:edit";
    //超管账号编辑（新增账号串行化，防并发重名）
    public static final String SYSADMIN_EDIT = "sys_lock:sys_admin:edit";
    //新增、删除用户与岗位绑定关系
    public static final String USER_POST_EDIT = "lock:user_post:edit";
    //新增、修改、删除用户与角色绑定关系
    public static final String USER_ROLE_EDIT = "lock:user_role:edit";
    //新增、修改、删除访问控制策略
    public static final String AR_EDIT = "sys_lock:access_restriction:edit";
    //新增、修改、删除动态数据源
    public static final String DY_DS_EDIT = "sys_lock:dy_ds:edit";
    //新增、修改、删除企业微信应用信息
    public static final String WORKWX_APPINFO_EDIT = "lock:work_wx_app_info:edit";
    //新增、修改、删除动态API
    public static final String DY_API_EDIT = "sys_lock:dy_api:edit";
    //新增、修改、删除MCP服务与工具
    public static final String MCP_SERVER_EDIT = "sys_lock:mcp_server:edit";
    //MCP密钥新增、修改、删除与授权重写
    public static final String MCP_KEY_EDIT = "sys_lock:mcp_key:edit";
    //MCP会话读改写（登记续期/连接状态/归属节点），后拼接会话缓存键保证会话粒度互斥；非sys_前缀按租户隔离
    public static final String MCP_SESSION_EDIT = "lock:mcp_session:edit:";
    //新增、修改、删除菜单
    public static final String MENU_EDIT = "sys_lock:menu:edit";
    //新增、修改、删除角色
    public static final String ROLE_EDIT = "lock:role:edit";
    //新增、修改、删除岗位
    public static final String POST_EDIT = "lock:post:edit";
    //新增、修改、删除资源
    public static final String RES_EDIT = "lock:res:edit";
    //新增、修改、删除岗位与部门关联关系
    public static final String POST_DEPT_EDIT = "lock:post_dept:edit";
    //新增、修改、删除岗位与资源关联关系
    public static final String POST_RES_EDIT = "lock:post_res:edit";
    //新增、修改、删除部门
    public static final String DEPT_EDIT = "lock:dept:edit";
    //新增、修改、删除配置
    public static final String CONFIG_EDIT = "sys_lock:config:edit";
    //重推请求
    public static final String RE_PUSH_REQ_LOG = "lock:repush_req_log:";
    //新增、修改、删除接口配置
    public static final String API_CONFIG_EDIT = "lock:api_config:edit";
    //新增、修改、删除接口客户端
    public static final String API_CLIENT_EDIT = "lock:api_client:edit";
    //获取本机workId
    public static final String WORK_ID = "sys_lock:workId:get";
    //新增、修改、删除长效token
    public static final String TOKEN_EDIT = "lock:token:edit";
    //用户会话缓存读改写（拼接用户ID：sys_lock:user_session:${userId}，避免多节点并发合并tokens/刷新权限快照互相覆盖）
    public static final String USER_SESSION_LOCK = "sys_lock:user_session:";
    //表结构差异执行（全局串行，避免多人同时执行 DDL）
    public static final String SCHEMA_SYNC_EXECUTE = "sys_lock:schema_sync:execute";
    //新增、删除文件
    public static final String FILE_EDIT = "sys_lock:file:edit";
    //新增、修改、删除通知
    public static final String NOTICE_EDIT = "sys_lock:notice:edit";
    //新增、修改通知已读记录
    public static final String NOTICE_USER_EDIT = "sys_lock:notice_user:edit";
    //导出权限清单
    public static final String PERM_EXPORT = "sys_lock:perm:export";
    //业务数据导出（所有业务共用一把：同一时刻只允许一个导出占用游标）
    public static final String BIZ_DATA_EXPORT = "sys_lock:biz_data:export";
    //进程日志文件导出（全局单任务互斥）
    public static final String LOG_FILE_EXPORT = "sys_lock:log_file_export:start";
    //导出资源清单
    public static final String RES_EXPORT = "sys_lock:res:export";
    //新增、修改、删除动态页面
    public static final String DYNAMIC_PAGE_EDIT = "sys_lock:dynamic_page:edit";
    //新增、修改、删除数据字典
    public static final String DICE_EDIT = "lock:dice:edit";
    //新增、修改、删除业务模块
    public static final String BIZ_MODEL_EDIT = "sys_lock:biz_model:edit";
    //新增、修改业务
    public static final String BUSINESS_EDIT = "sys_lock:business:edit";
    //新增、修改、删除数据模型
    public static final String BIZ_DESIGN_MODEL_EDIT = "sys_lock:biz_data_model:edit";
    //新增、修改、删除模型字段
    public static final String BIZ_DESIGN_FIELD_EDIT = "sys_lock:biz_model_field:edit";
    //新增、修改、删除视图
    public static final String BIZ_DESIGN_VIEW_EDIT = "sys_lock:biz_view:edit";
    //全量重建视图引用反向表（刻意不复用 BIZ_DESIGN_VIEW_EDIT：重建可能耗时几十秒，占着视图编辑锁会让这期间所有视图保存失败）
    public static final String BIZ_VIEW_REF_REBUILD = "sys_lock:biz_view_ref:rebuild";
    //全量重建工作流引用反向表（同 BIZ_VIEW_REF_REBUILD，不复用工作流编辑锁）
    public static final String BIZ_WORKFLOW_REF_REBUILD = "sys_lock:biz_workflow_ref:rebuild";
    //新增、修改、删除脚本
    public static final String BIZ_DESIGN_SCRIPT_EDIT = "sys_lock:biz_script:edit";
    //新增、修改、删除工作流
    public static final String BIZ_DESIGN_WORKFLOW_EDIT = "sys_lock:biz_workflow:edit";
    //新增、修改、删除打印模板
    public static final String BIZ_DESIGN_PRINT_TEMPLATE_EDIT = "sys_lock:biz_print_template:edit";
    //新增、修改、删除业务数据（拼接模型ID：sys_lock:biz_data:edit:${modelId}）
    public static final String BIZ_DATA_EDIT = "sys_lock:biz_data:edit:";
    //清理过期业务数据草稿
    public static final String BIZ_DATA_DRAFT_CLEAN = "sys_lock:biz_data_draft:clean";
    //工作流实例级操作（拼接实例ID：lock:flow:operate:${instanceId}，审批/驳回/超时扫描等串行兜底）
    public static final String FLOW_OPERATE = "lock:flow:operate:";
    //业务数据变更记录年表建表（变更日志按数据行创建年份分表，缺表时先锁内幂等建表再写日志）
    public static final String BIZ_CHANGE_LOG_TABLE_CREATE = "lock:biz_change_log_table_create";
    //新增、修改、删除AI模型
    public static final String AI_MODEL_EDIT = "lock:ai_model:edit";
    //新增、修改、删除AI知识库
    public static final String AI_KB_EDIT = "lock:ai_kb:edit";
    //新增、修改、删除AI应用
    public static final String AI_APP_EDIT = "lock:ai_app:edit";
    //新增、修改、删除业务查询方案
    public static final String BIZ_QUERY_PLAN_EDIT = "sys_lock:biz_query_plan:edit";
    //发布/回滚查询脚本（拼接脚本ID：sys_lock:biz_query_script:publish:${scriptId}）
    public static final String BIZ_QUERY_SCRIPT_PUBLISH = "sys_lock:biz_query_script:publish:";
    //保存字段计算定义（拼接模型ID：sys_lock:biz_calc_def:save:${modelId}）
    public static final String BIZ_CALC_DEF_SAVE = "sys_lock:biz_calc_def:save:";
    //新增/修改/删除外部只读模型的数据源配置
    public static final String BIZ_EXT_SOURCE_EDIT = "sys_lock:biz_ext_source:edit";
    //执行配置同步（正式区整包落库串行执行，避免并发同步互相覆盖）
    public static final String CONFIG_SYNC_APPLY = "sys_lock:config_sync:apply";
    //新增、修改、发布、删除在线组件
    public static final String ONLINE_COMP_EDIT = "sys_lock:online_comp:edit";
    //OA统一待办集成：系统参数启动初始化（全局表，跨节点串行避免重复创建与键名冲突）
    public static final String OA_TODO_CONFIG_INIT = "sys_lock:oa_todo:config_init";
    //OA统一待办集成：按租户初始化http客户端与外发接口（拼接租户ID：sys_lock:oa_todo:tenant_init:${compId}）
    public static final String OA_TODO_TENANT_INIT = "sys_lock:oa_todo:tenant_init:";
    //AI知识库索引快照构建（拼接知识库ID：sys_lock:ai_kb:index_build:${kbId}；kbId全局唯一，跨节点串行避免重复建图）
    public static final String AI_KB_INDEX_BUILD = "sys_lock:ai_kb:index_build:";
    //启动表结构同步（多实例同时启动时串行化建表/补列 DDL，避免并发 DDL 争抢元数据锁）
    public static final String SCHEMA_SYNC_STARTUP = "sys_lock:schema_sync:startup";
    //启动种子数据导入（多实例同时启动时串行化按库判存与补齐，避免并发重复插入种子行）
    public static final String SEED_INIT = "sys_lock:seed:init";
    //插件安装、启停、卸载（拼接插件ID：sys_lock:plugin:edit:${pluginId}）
    public static final String PLUGIN_EDIT = "sys_lock:plugin:edit:";
    //上传、修改、启停、删除自定义JDBC驱动（全局串行，避免同名驱动并发写入与目录/记录不一致）
    public static final String JDBC_DRIVER_EDIT = "sys_lock:jdbc_driver:edit";
}
