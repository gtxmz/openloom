package com.openloom.core.constant;

import java.util.Set;

/**
 * 权限相关常量清单
 */
public class Perms {
    /**
     * 岗位相关
     **/
    public static final String POST_LIST = "system:post:list";
    public static final String POST_EDIT = "system:post:edit";//添加或更新岗位
    public static final String POST_DELETE = "system:post:delete";//删除岗位
    /**
     * 公告与消息通知相关
     **/
    public static final String NOTICE_LIST = "system:notice:list";//查询公告与消息通知列表
    public static final String NOTICE_EDIT = "system:notice:edit";//发布或更新公告与消息通知
    public static final String NOTICE_DELETE = "system:notice:delete";//删除公告与消息通知
    /**
     * 部门相关
     **/
    public static final String DEPT_LIST = "system:dept:list";//查询部门列表
    public static final String DEPT_EDIT = "system:dept:edit";//添加或更新部门
    public static final String DEPT_DELETE = "system:dept:delete";//删除部门
    /**
     * 角色相关
     **/
    public static final String ROLE_LIST = "system:role:list";//查询角色列表
    public static final String ROLE_EDIT = "system:role:edit";//编辑角色（新增或更新）
    public static final String ROLE_DELETE = "system:role:delete";//删除角色
    /**
     * 菜单相关
     **/
    public static final String MENU_LIST = "system:menu:list";
    /**
     * 用户相关
     **/
    public static final String USER_LIST = "system:user:list";
    public static final String USER_ADD = "system:user:add";//新增用户
    public static final String USER_UPDATE = "system:user:update";//更新用户
    public static final String USER_DELETE = "system:user:delete";//删除用户
    public static final String USER_IMPORT = "system:user:import";//导入用户
    public static final String USER_EXPORT = "system:user:export";//导出用户
    public static final String USER_RESET_PWD = "system:user:resetPwd";//重置用户密码
    public static final String USER_ONLINE_LIST = "system:user:onlineList";//在线用户列表
    public static final String USER_ONLINE_KICK = "system:user:onlineKick";//踢掉在线用户
    public static final String USER_LOCKED_LIST = "system:user:lockedList";//被锁定的用户列表
    public static final String USER_UNLOCK = "system:user:unlock";//解锁用户
    /**
     * 资源相关
     **/
    public static final String RES_LIST = "system:res:list";//查询资源
    public static final String RES_EDIT = "system:res:edit";//更新资源
    public static final String RES_DELETE = "system:res:delete";//删除资源
    /**
     * 日志相关
     */
    public static final String LOG_OP_LIST = "system:oplog:list";
    public static final String LOG_OP_CLEAR = "system:oplog:clear";
    public static final String LOG_REQ_LIST = "system:reqlog:list";
    public static final String LOG_REQ_CLEAR = "system:reqlog:clear";
    public static final String LOG_REQ_RE_PUSH = "system:reqlog:repush";
    public static final String LOG_REQ_API_CONFIG = "system:reqlog:apiconfig";
    public static final String LOG_ACCESS_LIST = "system:accesslog:list";
    public static final String LOG_ACCESS_CLEAR = "system:accesslog:clear";
    public static final String LOG_ACCESS_CHANGE_STATUS = "system:accesslog:changeStatus";
    public static final String LOG_ERROR_LIST = "system:errorlog:list";
    public static final String LOG_LOGIN_LIST = "system:loginlog:list";
    public static final String LOG_WORKWX_LIST = "system:workwxlog:list";
    /**
     * 权限相关
     */
    public static final String PERM_USER_MENU = "system:perm:userMenu";//查看用户对应的菜单权限
    public static final String PERM_MENU_USER = "system:perm:menuUser";//查看菜单对应的用户
    public static final String PERM_MENU_OPERATE = "system:perm:menuOperate";//操作菜单权限
    public static final String PERM_USER_RES = "system:perm:userRes";//查看用户对应的资源权限
    public static final String PERM_RES_USER = "system:perm:resUser";//查看资源对应的用户
    public static final String PERM_RES_OPERATE = "system:perm:resOperate";//操作资源权限
    public static final String PERM_USER_BIZ = "system:perm:userBiz";//查看用户对应的业务数据权限
    public static final String PERM_BIZ_USER = "system:perm:bizUser";//查看业务数据对应的用户
    public static final String PERM_EXPORT = "system:perm:export";//导出权限
    /**
     * 参数配置相关
     */
    public static final String CONFIG_LIST = "system:config:list";
    public static final String CONFIG_REFRESH_CACHE = "system:config:refreshCache";
    /**
     * 外部接口相关
     */
    public static final String API_CONFIG_LIST = "system:apiConfig:list";
    /**
     * 访问控制相关
     */
    public static final String AR_LIST = "system:ar:list";
    public static final String AR_EDIT = "system:ar:edit";
    public static final String AR_DELETE = "system:ar:delete";
    /**
     * 文件相关
     */
    public static final String FILE_LIST = "system:file:list";
    public static final String FILE_DOWNLOAD = "system:file:download";
    /**
     * AI 模型相关
     */
    public static final String AI_MODEL_LIST = "system:aiModel:list";//查询AI模型列表
    public static final String AI_MODEL_EDIT = "system:aiModel:edit";//新增或更新AI模型
    public static final String AI_MODEL_DELETE = "system:aiModel:delete";//删除AI模型
    /**
     * AI 知识库相关
     */
    public static final String AI_KB_LIST = "system:aiKb:list";//查询知识库列表
    public static final String AI_KB_EDIT = "system:aiKb:edit";//新增或更新知识库
    public static final String AI_KB_DELETE = "system:aiKb:delete";//删除知识库
    public static final String AI_KB_DOC_LIST = "system:aiKbDoc:list";//查询知识库文档列表
    public static final String AI_KB_DOC_EDIT = "system:aiKbDoc:edit";//上传或重新编码知识库文档
    public static final String AI_KB_DOC_DELETE = "system:aiKbDoc:delete";//删除知识库文档
    /**
     * AI 应用相关
     */
    public static final String AI_APP_LIST = "system:aiApp:list";//查询AI应用列表
    public static final String AI_APP_EDIT = "system:aiApp:edit";//新增或更新AI应用
    public static final String AI_APP_DELETE = "system:aiApp:delete";//删除AI应用
    public static final String AI_APP_PUBLISH = "system:aiApp:publish";//发布或停用AI应用
    /**
     * 数据处理流通知渠道相关
     **/
    public static final String DATAFLOW_NOTIFY_CHANNEL_LIST = "system:dataflowNotifyChannel:list";//查询通知渠道与渠道类型
    public static final String DATAFLOW_NOTIFY_CHANNEL_EDIT = "system:dataflowNotifyChannel:edit";//新增或更新通知渠道
    public static final String DATAFLOW_NOTIFY_CHANNEL_DELETE = "system:dataflowNotifyChannel:delete";//删除通知渠道
    /**
     * 企业微信应用相关
     */
    public static final String WORKWX_APP_LIST = "system:workwxApp:list";//查询企业微信应用列表
    public static final String WORKWX_APP_EDIT = "system:workwxApp:edit";//新增或更新企业微信应用
    public static final String WORKWX_APP_DELETE = "system:workwxApp:delete";//删除企业微信应用
    /**
     * AI 聊天记录相关
     */
    public static final String AI_CHAT_LIST = "system:aiChat:list";//查询AI应用聊天记录
    public static final String AI_CHAT_DELETE = "system:aiChat:delete";//删除AI应用聊天记录
    /**
     * 数据字典相关
     */
    public static final String DICT_EDIT = "system:dict:edit";
    public static final String DICT_ITEM_EDIT = "system:dictItem:edit";
    /**
     * 业务数据相关（通用数据运行时）
     * 动态权限码按业务ID逐个生成，格式 biz:data:{businessId}:page|get|start|flowEdit|delete，
     * 由角色管理的业务授权（sys_role_biz_perm）经 PermService.getBtnList 拼成完整码并入用户权限清单
     */
    public static final String BIZ_DATA_PERM_PREFIX = "biz:data:";
    public static final String BIZ_PERM_TYPE_PAGE = "page";//业务列表查询
    public static final String BIZ_PERM_TYPE_GET = "get";//表单详情查看
    public static final String BIZ_PERM_TYPE_START = "start";//发起流程
    public static final String BIZ_PERM_TYPE_FLOW_EDIT = "flowEdit";//流程编辑（对已有数据发起编辑流程）
    public static final String BIZ_PERM_TYPE_DELETE = "delete";//删除（对已有数据发起删除流程）
    /**
     * 合法业务权限点集合（旧值 edit 已下线，读取授权时按此集合过滤）
     */
    public static final Set<String> BIZ_PERM_TYPES = Set.of(
            BIZ_PERM_TYPE_PAGE, BIZ_PERM_TYPE_GET, BIZ_PERM_TYPE_START,
            BIZ_PERM_TYPE_FLOW_EDIT, BIZ_PERM_TYPE_DELETE);

    /**
     * 业务查询方案与查询脚本相关（方案配置与脚本发布授予平台管理员）
     */
    public static final String BIZ_QUERY_PLAN_VIEW = "system:bizQueryPlan:view";//读取设置查看
    public static final String BIZ_QUERY_PLAN_EDIT = "system:bizQueryPlan:edit";//查询方案新增/修改/删除
    public static final String BIZ_QUERY_SCRIPT_DEV = "system:bizQueryScript:dev";//查询脚本新增/修改
    public static final String BIZ_QUERY_SCRIPT_PUBLISH = "system:bizQueryScript:publish";//查询脚本发布/回滚
    public static final String BIZ_QUERY_SCRIPT_DEBUG = "system:bizQueryScript:debug";//查询脚本试运行
    public static final String BIZ_EXT_SOURCE_VIEW = "system:bizExtSource:view";//外部只读模型数据源配置查看
    public static final String BIZ_EXT_SOURCE_EDIT = "system:bizExtSource:edit";//外部只读模型数据源配置新增/修改/删除
    /**
     * 表结构同步相关
     */
    public static final String SCHEMA_SYNC_SCAN = "system:schemaSync:scan";//扫描平台表结构差异
    public static final String SCHEMA_SYNC_EXECUTE = "system:schemaSync:execute";//执行表结构同步 DDL
    /**
     * 插件管理相关
     */
    public static final String PLUGIN_LIST = "system:plugin:list";//查询插件与版本历史
    public static final String PLUGIN_UPLOAD = "system:plugin:upload";//上传并安装插件
    public static final String PLUGIN_ENABLE = "system:plugin:enable";//启用或停用插件
    public static final String PLUGIN_UNINSTALL = "system:plugin:uninstall";//卸载插件

    /**
     * 拼接业务数据动态权限码
     *
     * @param businessId 业务ID
     * @param type       权限点类型，取值见 BIZ_PERM_TYPE_* 常量
     * @return 完整权限码，如 biz:data:4688000000000000:page
     */
    public static String bizDataPerm(Long businessId, String type) {
        return BIZ_DATA_PERM_PREFIX + businessId + ":" + type;
    }

    /**
     * 判断是否为合法业务权限点
     *
     * @param type 权限点类型
     * @return true=合法
     */
    public static boolean isValidBizPermType(String type) {
        return type != null && BIZ_PERM_TYPES.contains(type);
    }
}
