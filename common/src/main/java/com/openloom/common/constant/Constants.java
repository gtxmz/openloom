package com.openloom.common.constant;

/**
 * 通用常量信息
 */
public class Constants {
    /**
     * 系统配置数据在缓存中的key的前缀
     */
    public static final String SYS_CONFIG_PRE_SYMBOLS = "sys_config:";
    /**
     * 用于生成随机字符串的字符合集
     */
    public static final String CHARACTERS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    public static final String CHARACTERS_UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    public static final String CHARACTERS_UPPER_HEX = "ABCDEF0123456789";
    /**
     * 记录因登录密码错误尝试次数过多导致被禁用的IP储存在缓存中的key的前缀
     */
    public static final String LOGIN_IP_BLACKLIST_PRE_SYMBOLS = "auth:black_list:";
    /**
     * 缓存中记录的登录错误重试次数的key的前缀
     */
    public static final String LOGIN_RETRY_COUNT_PRE_SYMBOLS = "auth:login_retry:";
    /**
     * 记录因登录密码错误累计次数过多导致账号被锁定（与IP无关）的key的前缀
     */
    public static final String ACCOUNT_LOCK_PRE_SYMBOLS = "auth:account_lock:";
    /**
     * 缓存中记录的账号级登录失败累计次数的key的前缀（用于账号级累计锁定，独立于login_retry计数）
     */
    public static final String ACCOUNT_FAIL_COUNT_PRE_SYMBOLS = "auth:account_fail:";
    /**
     * 超管绑定登录令牌（TOTP）时暂存待确认密钥的key的前缀
     */
    public static final String TOTP_BIND_PRE_SYMBOLS = "auth:totp_bind:";
    /**
     * 已消费动态码（TOTP）的(账号,时间步长)记录前缀：校验成功后按步长登记并拒绝重复消费，
     * 实现动态码一次性；含多种登录场景（登录前无租户上下文共用），须用sys_前缀
     */
    public static final String TOTP_USED_PRE_SYMBOLS = "sys_auth:totp_used:";
    /**
     * 接口限流令牌桶的key前缀（IP/设备维度，登录前无租户上下文，须用sys_前缀避免拼接租户id）
     */
    public static final String RATE_LIMIT_PRE_SYMBOLS = "sys_auth:rl:";
    /**
     * 接口限流令牌桶的key前缀（账号维度，租户内隔离，经getFinalKey自动拼接租户id）
     */
    public static final String RATE_LIMIT_ACCOUNT_PRE_SYMBOLS = "auth:rl:";
    /**
     * 前端注入的设备指纹请求头名称
     */
    public static final String BROWSER_ID_HEADER = "browserId";
    /**
     * 前端访问分享动态页面时注入的页面ID请求头名称（文件预览类直连URL场景经查询参数传递同名参数）
     */
    public static final String SHARE_PAGE_ID_HEADER = "sharePageId";
    /**
     * 文件上传/下载/删除时传递的上下文类型请求头名称（同时支持同名查询参数）
     */
    public static final String CONTEXT_TYPE_HEADER = "contextType";
    /**
     * 文件上传/下载/删除时传递的上下文ID请求头名称（同时支持同名查询参数）
     */
    public static final String CONTEXT_ID_HEADER = "contextId";
    /**
     * 文件上传/下载/删除时传递的数据模型ID请求头名称（BIZ_DATA/BIZ_DATA_DRAFT 场景使用，同时支持同名查询参数）
     */
    public static final String CONTEXT_MODEL_ID_HEADER = "contextModelId";
    /**
     * 行为验证码校验通过后发放的一次性凭证的key前缀（登录前无租户上下文，须用sys_前缀）
     */
    public static final String CAPTCHA_TOKEN_PRE_SYMBOLS = "sys_auth:captcha_token:";
    /**
     * 滑块验证码发证限流（同一IP每分钟发证次数）的key前缀（登录前无租户上下文，须用sys_前缀）
     */
    public static final String CAPTCHA_GEN_LIMIT_PRE_SYMBOLS = "sys_auth:captcha_gen:";
    /**
     * adSSO 免密登录补验动态码时暂存待验证凭证的key前缀（登录前无租户上下文，须用sys_前缀；值内自含租户ID与账号）
     */
    public static final String ADSSO_TOTP_TOKEN_PRE_SYMBOLS = "sys_auth:adsso_totp_token:";
    /**
     * adSSO 补验动态码的失败次数key前缀（后拼待验证凭证，登录前无租户上下文，须用sys_前缀）
     */
    public static final String ADSSO_TOTP_FAILURE_PRE_SYMBOLS = "sys_auth:adsso_totp_fail:";
    /**
     * tianai-captcha 内部缓存（验证码答案/状态）桥接到ICacheService时的key前缀（须用sys_前缀跨节点/跨租户共享）
     */
    public static final String CAPTCHA_TAC_PRE_SYMBOLS = "sys_auth:tac:";
    /**
     * 风控：记录同一IP登录失败次数的key前缀（登录前无租户上下文，须用sys_前缀）
     */
    public static final String RISK_IP_FAIL_PRE_SYMBOLS = "sys_auth:risk:ip_fail:";
    /**
     * 风控：记录同一设备登录失败次数的key前缀（须用sys_前缀）
     */
    public static final String RISK_DEV_FAIL_PRE_SYMBOLS = "sys_auth:risk:dev_fail:";
    /**
     * 风控：记录同一设备尝试过的账号列表的key前缀（逗号分隔，用于撞库检测，须用sys_前缀）
     */
    public static final String RISK_DEV_ACCOUNTS_PRE_SYMBOLS = "sys_auth:risk:dev_accounts:";
    /**
     * 限流：记录同一IP在窗口内出现过的设备指纹集合的key前缀（逗号分隔，用于识别伪造轮换的browserId，须用sys_前缀）
     */
    public static final String RATE_LIMIT_DEVICE_SWITCH_PRE_SYMBOLS = "sys_auth:rl:dev_switch:";
    /**
     * 登录安全告警去重标记的key前缀（后拼 {告警类型}:{维度值}，须用sys_前缀，登录前无租户上下文）
     */
    public static final String SEC_ALERT_PRE_SYMBOLS = "sys_auth:sec_alert:";
    /**
     * 缓存中记录的登录用户的信息的KEY前缀
     */
    public static final String LOGIN_USER_INFO = "auth:user_info:";
    public static final String TOKEN_INFO_KEY = "sys_auth:token:";
    /**
     * 在线会话索引key前缀（后拼租户ID，成员为token原文；读取时批量取token信息并修剪已失效成员，避免全库SCAN）
     */
    public static final String ONLINE_USER_SET_PRE_SYMBOLS = "sys_auth:online:";
    /**
     * 在线用户列表结果的短缓存key前缀（后拼 租户ID:是否超管:规范化过滤条件，须用sys_前缀避免被自动加租户前缀）
     */
    public static final String ONLINE_USER_LIST_CACHE_PRE_SYMBOLS = "sys_auth:online_list:";
    public static final String SIMULATE_LOGIN_TOKEN_KEY = "auth:simulate_login_token:";
    /**
     * 前端登录页面的url
     */
    public static String LOGIN_URL = "/#/login";
    /**
     * 随机字符串键值前缀
     */
    public static final String RANDOM_KEY_PRE_SYMBOLS = "sys_auth:random_key:";
    //签名算法HmacSha256
    public static final String HMAC_SHA256 = "HmacSHA256";
    //编码UTF-8
    public static final String ENCODING = "UTF-8";
    //换行符
    public static final String LF = "\n";
    //串联符
    public static final String SPE1 = ",";
    //示意符
    public static final String SPE2 = ":";
    //连接符
    public static final String SPE3 = "&";
    //赋值符
    public static final String SPE4 = "=";
    //问号符
    public static final String SPE5 = "?";
    //参与签名的系统Header前缀,只有指定前缀的Header才会参与到签名中
    public static final String CA_HEADER_TO_SIGN_PREFIX_SYSTEM = "x-ca-";
    public static final String HEART_BEAT_PATH = "/auth/heartbeat";
    //受限待办免登跳转的临时标记cookie（前端守卫读即删，转为会话级受限标记）
    public static final String TODO_SESSION_COOKIE = "todoSession";
    //adSSO 免密登录待验证凭证cookie：服务端只从该cookie读取凭证并比对来源，请求参数中的凭证一律忽略；
    //前端登录页仍读取该cookie以触发动态码弹框（改成HttpOnly需同步调整前端触发方式）
    public static final String ADSSO_TOTP_COOKIE = "adssoTotpToken";
}