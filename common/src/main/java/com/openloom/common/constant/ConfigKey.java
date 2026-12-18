package com.openloom.common.constant;

public class ConfigKey {
    /**
     * 系统标题
     */
    public static final String TITLE = "open-loom.title";
    /**
     * 是否在系统名称下方显示公司/租户名称
     */
    public static final String TITLE_SHOW_COMPANY_NAME = "open-loom.title.show-company-name";
    /**
     * 系统版本
     */
    public static final String VERSION = "open-loom.version";
    /**
     * 单公司/租户模式，该模式下所有涉及到compId的都会默认为数据库中按sort排序的第一个
     */
    public static final String SINGLE_COMPANY = "open-loom.single.company";
    /**
     * 是否启用集群模式
     */
    public static final String CLUSTER_ENABLED = "open-loom.cluster.enabled";
    /**
     * 当前节点ID：集群内唯一标识，缺省按数据源 workerId 生成
     */
    public static final String CLUSTER_NODE_ID = "open-loom.cluster.node-id";
    /**
     * 当前节点对外服务地址（protocol://host:port）：非 leader 节点透明转发与本节点注册使用
     */
    public static final String CLUSTER_ADVERTISE_URL = "open-loom.cluster.advertise-url";
    /**
     * leader 租约时长（毫秒），默认 15000
     */
    public static final String CLUSTER_LEADER_LEASE_MS = "open-loom.cluster.leader-lease-ms";
    /**
     * 节点心跳与 leader 续租周期（毫秒），缺省为租约时长的三分之一
     */
    public static final String CLUSTER_HEARTBEAT_INTERVAL_MS = "open-loom.cluster.heartbeat-interval-ms";
    /**
     * 节点存活判定过期倍数：心跳时间超过「倍数 × 周期」视为离线，默认 3
     */
    public static final String CLUSTER_NODE_EXPIRE_FACTOR = "open-loom.cluster.node-expire-factor";
    /**
     * 仅 leader 处理的请求路径前缀（默认 /master/），非 leader 节点透明转发到当前 leader
     */
    public static final String CLUSTER_FORWARD_PATH_PREFIX = "open-loom.cluster.forward.path-prefix";
    /**
     * 透明转发的最大跳数，超过即拒绝，防止集群内形成转发环，默认 2
     */
    public static final String CLUSTER_FORWARD_MAX_HOPS = "open-loom.cluster.forward.max-hops";
    /**
     * 转发连接主节点的超时（毫秒），默认 3000
     */
    public static final String CLUSTER_FORWARD_CONNECT_TIMEOUT_MS = "open-loom.cluster.forward.connect-timeout-ms";
    /**
     * 转发等待主节点响应的读超时（毫秒），默认 60000
     */
    public static final String CLUSTER_FORWARD_READ_TIMEOUT_MS = "open-loom.cluster.forward.read-timeout-ms";
    /**
     * 转发上传类请求（multipart/二进制流）的读写超时（毫秒），默认 120000
     */
    public static final String CLUSTER_FORWARD_UPLOAD_TIMEOUT_MS = "open-loom.cluster.forward.upload-timeout-ms";
    /**
     * 升级"先铺后切"准备超时（秒）：等待各节点就绪到目标版本的上限，超时中止且期望态不变，默认 90
     */
    public static final String CLUSTER_PLUGIN_PREPARE_TIMEOUT_SECONDS = "open-loom.cluster.plugin.prepare-timeout-seconds";
    /**
     * 插件停用排空超时（秒）：等待在途执行归零的上限，超时强制继续并告警，默认 30
     */
    public static final String CLUSTER_PLUGIN_DRAIN_TIMEOUT_SECONDS = "open-loom.cluster.plugin.drain-timeout-seconds";
    /**
     * 插件全量对账周期（秒）：兜底事件丢失时的最坏收敛上界，默认 60
     */
    public static final String CLUSTER_PLUGIN_RECONCILE_SECONDS = "open-loom.cluster.plugin.reconcile-seconds";
    /**
     * 定时任务期望态对账周期（秒）：兜底任务事件丢失或节点离线期间错过的任务变更，按分钟粒度注册，默认 60
     */
    public static final String CLUSTER_TASK_RECONCILE_SECONDS = "open-loom.cluster.task-reconcile-seconds";
    /**
     * 动态数据源运行态对账周期（秒）：仅集群模式生效，兜底事件丢失或节点离线期间错过的变更，默认 60
     */
    public static final String CLUSTER_DYNAMIC_DATASOURCE_RECONCILE_SECONDS = "open-loom.cluster.dydatasource-reconcile-seconds";
    /**
     * 新建动态数据源时节点间准备/回滚调用的超时（毫秒），默认 30000
     */
    public static final String CLUSTER_DYNAMIC_DATASOURCE_SYNC_TIMEOUT_MS = "open-loom.cluster.dydatasource-sync-timeout-ms";
    /**
     * 集群事件总线同步发布等待订阅方处理的超时（秒），默认 5：超时/订阅方出错只记日志，不阻断发布方业务
     */
    public static final String CLUSTER_EVENT_TIMEOUT_SECONDS = "open-loom.cluster.event.timeout-seconds";
    /**
     * 访问控制策略周期刷新间隔（秒），仅集群模式生效，默认 30：兜底事件丢失或节点重启错窗
     */
    public static final String CLUSTER_AR_REFRESH_SECONDS = "open-loom.cluster.ar-refresh-seconds";
    /**
     * 每个插件保留的历史版本数（回滚按此清单可选）：默认 3
     */
    public static final String PLUGIN_KEEP_VERSIONS = "open-loom.plugin.keep-versions";
    /**
     * 插件失效版本共享资产清理的安全期（分钟）：安装时间早于此刻的版本才参与删除，默认 30
     */
    public static final String PLUGIN_CLEANUP_SAFE_MINUTES = "open-loom.plugin.cleanup-safe-minutes";
    /**
     * 定时任务漏执行窗口（秒）：fireTime 早于「当前时间 - 该窗口」视为漏执行，只标记不自动执行，默认 60
     */
    public static final String JOB_MISFIRE_WINDOW_SECONDS = "open-loom.job.misfire-window-seconds";
    /**
     * 定时任务最大尝试次数（首次执行 + 重试），默认 3
     */
    public static final String JOB_MAX_ATTEMPTS = "open-loom.job.max-attempts";
    /**
     * 定时任务补偿扫描周期（秒），默认 60
     */
    public static final String JOB_SCAN_SECONDS = "open-loom.job.scan-seconds";
    /**
     * 定时任务认领租约时长（秒）：认领后超过该时长仍未收尾视为认领节点失联，默认 600
     */
    public static final String JOB_CLAIM_LEASE_SECONDS = "open-loom.job.claim-lease-seconds";
    /**
     * 定时任务触发协调记录保留天数（终态行按 fireTime 清理），默认 30；未配置或小于等于0不清理
     */
    public static final String JOB_FIRE_RETAIN_DAYS = "open-loom.job.fire-retain-days";
    /**
     * Redis 部署模式：single / sentinel / cluster，默认 single
     */
    public static final String REDIS_MODE = "open-loom.redis.mode";
    /**
     * 集群模式 Redisson 专用 Netty IO 线程数（平台线程）：未配置按 CPU*2 取 4~32
     */
    public static final String REDIS_IO_THREADS = "open-loom.redis.io-threads";
    /**
     * 集群模式 Redisson 内部回调线程数（平台线程）：未配置按 CPU*4 取 8~64
     */
    public static final String REDIS_WORKER_THREADS = "open-loom.redis.worker-threads";
    /**
     * 最多允许几次登录错误，达到该次数后访问者IP将被锁定
     */
    public static final String LOGIN_RETRY_COUNT = "open-loom.login.retry-count";
    /**
     * IP锁定的时长（分钟）
     */
    public static final String IP_LOCK_TIME = "open-loom.login.ip-lock-time";
    /**
     * 账号级累计锁定阈值：登录失败累计达到该次数后账号被锁定（与IP无关，换IP不可绕过），0表示不启用
     */
    public static final String ACCOUNT_LOCK_COUNT = "open-loom.login.account-lock-count";
    /**
     * 账号级累计锁定的时长（分钟）
     */
    public static final String ACCOUNT_LOCK_TIME = "open-loom.login.account-lock-time";
    /**
     * 账号被锁定时是否紧急通知管理员
     */
    public static final String ACCOUNT_LOCK_ALERT = "open-loom.login.account-lock-alert";
    /**
     * 接口限流总开关
     */
    public static final String RATE_LIMIT_ENABLED = "open-loom.ratelimit.enabled";
    /**
     * 接口限流场景参数key的统一前缀，完整key形如 open-loom.ratelimit.{scene}.{dim}-capacity / open-loom.ratelimit.{scene}.{dim}-rate，
     * 其中scene取值见RateLimitScene枚举的keyName，dim取值见RateLimitDim枚举的infix（ip/dev/acc），
     * 参数缺失时使用场景内置默认值；容量或速率小于等于0时表示该维度不限流
     */
    public static final String RATE_LIMIT_PRE = "open-loom.ratelimit.";
    /**
     * 是否打印SQL
     */
    public static final String PRINT_SQL = "open-loom.db.print-sql";
    /**
     * 慢SQL的定义，默认超过2秒即为慢SQL
     */
    public static final String SLOW_SQL = "open-loom.db.slow-sql";
    /**
     * 是否记录慢SQL
     */
    public static final String RECORD_SLOW_SQL = "open-loom.db.record-slow-sql";
    /**
     * 启动时是否自动同步数据库表结构（判存建表、补索引、补列），默认 true
     */
    public static final String SCHEMA_SYNC_ENABLED = "open-loom.db.schema-sync-enabled";
    /**
     * 启动时是否对已存在且实体声明了主键、物理表却缺主键的表补建主键，默认 true
     */
    public static final String PRIMARY_KEY_SYNC_ENABLED = "open-loom.db.sync-primary-key-enabled";
    /**
     * 启动时是否自动导入初始化种子数据（仅目标表无任何物理行时导入），默认 false
     */
    public static final String SEED_ENABLED = "open-loom.seed.enabled";
    /**
     * 是否开启全局接口日志记录（访问日志记录）
     */
    public static final String GLOBAL_API_LOG = "open-loom.log.globalApiLog";
    /**
     * 是否使用主库进行日志记录
     */
    public static final String USE_MASTER_IN_LOG = "open-loom.log.useMasterInLog";
    /**
     * 操作日志记录过期时间（天）
     */
    public static final String OPERATION_LOG_EXP = "open-loom.log.opLogExp";
    /**
     * 访问日志记录过期时间（天）
     */
    public static final String ACCESS_LOG_EXP = "open-loom.log.accessLogExp";
    /**
     * 错误日志记录过期时间（天）
     */
    public static final String ERROR_LOG_EXP = "open-loom.log.errorLogExp";
    /**
     * 登录日志记录过期时间（天）
     */
    public static final String LOGIN_LOG_EXP = "open-loom.log.loginLogExp";
    /**
     * 请求日志记录过期时间（天）
     */
    public static final String REQ_LOG_EXP = "open-loom.log.reqLogExp";
    /**
     * 定时任务日志记录过期时间（天）
     */
    public static final String TASK_LOG_EXP = "open-loom.log.taskLogExp";
    /**
     * MCP 工具调用日志记录过期时间（天），为0则永不过期
     */
    public static final String MCP_LOG_EXP = "open-loom.log.mcpLogExp";
    /**
     * 企业微信主动发送消息日志记录过期时间（天），为0则永不过期
     */
    public static final String WORKWX_LOG_EXP = "open-loom.log.workwxLogExp";
    /**
     * 日志正文转存阈值（字节），请求体或响应体超过该值时转存为独立文件，默认 65536
     */
    public static final String LOG_PAYLOAD_LIMIT_BYTES = "open-loom.log.payloadLimitBytes";
    /**
     * 日志批量写库失败后降级补录文件所在目录，默认 logs
     */
    public static final String LOG_SPILL_DIR = "open-loom.log.spillDir";
    /**
     * 进程日志导出可选日期范围最大天数，默认 31
     */
    public static final String LOG_EXPORT_MAX_RANGE_DAYS = "open-loom.log.exportMaxRangeDays";
    /**
     * 进程日志导出结果保留小时数，默认 24
     */
    public static final String LOG_EXPORT_KEEP_HOURS = "open-loom.log.exportKeepHours";
    /**
     * 进程日志导出临时文件目录，为空时回退 java.io.tmpdir
     */
    public static final String LOG_EXPORT_TMP_DIR = "open-loom.log.exportTmpDir";
    /**
     * 进程日志导出单次最大总字节数，默认 8GB
     */
    public static final String LOG_EXPORT_MAX_TOTAL_BYTES = "open-loom.log.exportMaxTotalBytes";
    /**
     * 文件过期时间（天）
     */
    public static final String FILE_EXP = "open-loom.file.exp";
    /**
     * 文件在线预览服务（kkFileView）地址，形如 https://host:8012，留空表示预览功能未启用
     */
    public static final String FILE_PREVIEW_SERVER = "open-loom.file.preview.server";
    /**
     * 本系统访问地址，即预览服务拉取文件时使用的本系统对外地址（须预览服务器可达，
     * 形如 https://host/api），留空表示预览功能未启用
     */
    public static final String FILE_PREVIEW_SOURCE_BASE = "open-loom.file.preview.source-base";
    /**
     * 免密取流接口的IP白名单正则，留空表示拒绝所有访问。
     * 与登录IP限制不同，此处不允许"为空即放行"，避免漏配等同于对全网开放文件读取
     */
    public static final String FILE_PREVIEW_IP_LIMIT = "open-loom.file.preview.ip-limit";
    /**
     * 默认密码
     */
    public static final String DEFAULT_PWD = "open-loom.login.default-pwd";
    /**
     * 存储类型：shared=共享存储卷（默认）；s3=S3 兼容对象存储（MinIO/Ceph/OSS-S3/AWS）
     */
    public static final String STORAGE_TYPE = "open-loom.storage.type";
    /**
     * 共享存储根目录，为空时使用缺省根目录
     */
    public static final String STORAGE_SHARED_ROOT = "open-loom.storage.shared.root";
    /**
     * 本地缓存目录（s3 模式下的随机访问/类加载落盘位置），为空时取系统临时目录
     */
    public static final String STORAGE_LOCAL_CACHE_DIR = "open-loom.storage.local-cache-dir";
    /**
     * S3 服务端点（形如 http://127.0.0.1:9000，缺省按 http 补全协议）
     */
    public static final String STORAGE_S3_ENDPOINT = "open-loom.storage.s3.endpoint";
    /**
     * S3 AccessKey
     */
    public static final String STORAGE_S3_ACCESS_KEY = "open-loom.storage.s3.access-key";
    /**
     * S3 SecretKey
     */
    public static final String STORAGE_S3_SECRET_KEY = "open-loom.storage.s3.secret-key";
    /**
     * S3 存储桶
     */
    public static final String STORAGE_S3_BUCKET = "open-loom.storage.s3.bucket";
    /**
     * S3 区域，为空时使用服务端默认
     */
    public static final String STORAGE_S3_REGION = "open-loom.storage.s3.region";
    /**
     * S3 对象键前缀，用于多环境共桶隔离
     */
    public static final String STORAGE_S3_PREFIX = "open-loom.storage.s3.prefix";
    /**
     * S3 分片上传阈值（字节）：文件大于该值改用 multipart 上传；小于等于 0 表示关闭分片、始终单次 PUT
     */
    public static final String STORAGE_S3_MULTIPART_THRESHOLD = "open-loom.storage.s3.multipart-threshold";
    /**
     * S3 分片大小（字节）：不能小于 5MB（S3 协议要求除最后一片外每片不小于 5MB），非法值按默认处理
     */
    public static final String STORAGE_S3_MULTIPART_PART_SIZE = "open-loom.storage.s3.multipart-part-size";
    /**
     * 自定义 JDBC 驱动目录，为空时取 {存储根}/jdbc-driver
     */
    public static final String STORAGE_JDBC_DIR = "open-loom.storage.jdbc-dir";
    /**
     * 是否启用存量文件迁移任务（local-abs → 当前后端）
     */
    public static final String STORAGE_MIGRATE_ENABLED = "open-loom.storage.migrate.enabled";
    /**
     * 系统是否允许登录（针对除管理员外的所有人）
     */
    public static final String ALLOW_LOGIN = "open-loom.login.allowLogin";
    /**
     * 正式服务器地址（多个用英文逗号分隔），会根据配置的IP检查当前的运行环境是否prd
     */
    public static final String SERVER = "open-loom.server";
    /**
     * solon环境
     */
    public static final String SOLON_ENV = "solon.env";
    /**
     * 日志级别
     */
    public static final String LOG_LEVEL = "open-loom.log.level";
    /**
     * 校验密码强度是否符合要求的正则表达式
     */
    public static final String PWD_REG = "open-loom.login.pwd-reg";
    /**
     * 密码强度校验失败后的提示
     */
    public static final String PWD_PROMPT = "open-loom.login.pwd-prompt";
    /**
     * 登录IP限制，为空表示不限制，必须是有效的正则表达式，不为空则访问者IP必须与正则匹配
     */
    public static final String IP_LIMIT_LOGIN = "open-loom.login.ip-limit";
    /**
     * 与最近多少次的密码不能相同，0或空表示不限制
     */
    public static final String PWD_REPEAT_COUNT = "open-loom.login.pwd-repeat-count";
    /**
     * token名称
     */
    public static final String TOKEN_NAME = "open-loom.login.token.name";
    /**
     * token过期时间
     */
    public static final String TOKEN_TIMEOUT = "open-loom.login.token.timeout";
    /**
     * token绝对生命周期（秒）：登录后无论是否活跃，超过该时长即强制重新登录
     */
    public static final String TOKEN_ABSOLUTE_TIMEOUT = "open-loom.login.token.absolute-timeout";
    /**
     * 是否校验token对应的IP，若校验，IP变更后token失效，仅对PC端登录有效
     */
    public static final String TOKEN_CHECK_IP = "open-loom.login.token.check-ip";
    /**
     * 单一登录策略：off:关闭，strategy1：后登录踢出先登录，strategy2：已登录禁止再登录
     */
    public static final String SINGLE_SIGN_ON = "open-loom.login.Single-Sign-On";
    /**
     * 域账号格式，默认为5位数字
     */
    public static final String AD_ACCOUNT_FORMAT = "open-loom.user.ad-account-format";
    /**
     * 域账号格式提示
     */
    public static final String AD_ACCOUNT_FORMAT_PROMPT = "open-loom.user.ad-account-format-prompt";
    /**
     * 账号格式正则表达式（非域账号）
     */
    public static final String ACCOUNT_FORMAT = "open-loom.user.account-format";
    /**
     * 账号格式提示（非域账号）
     */
    public static final String ACCOUNT_FORMAT_PROMPT = "open-loom.user.account-format-prompt";
    /**
     * 是否允许公司/租户管理员单点登录
     */
    public static final String ALLOW_ADMIN_SSO_LOGIN = "open-loom.login.allow-admin-sso-login";
    /**
     * 密码不包含3个或以上的连续的字母或者数字
     */
    public static final String PWD_CONTINUOUS = "open-loom.login.pwd-continuous";
    /**
     * 密码不包含账号
     */
    public static final String PWD_NO_ACCOUNT = "open-loom.login.pwd-no-account";
    /**
     * 前端版本号
     */
    public static final String FRONTEND_VERSION = "open-loom.frontend.version";
    /**
     * fine-report的sso公钥
     */
    public static final String FINE_REPORT_SSO_PUBLIC_KEY = "open-loom.fine-report.sso-public-key";
    public static final String FINE_REPORT_USER_INFO_KEY = "open-loom.fine-report.user-info-key";
    /**
     * 代理IP列表
     */
    public static final String PROXY_IP_LIST = "open-loom.proxy.ip.list";
    /**
     * 集群内部转发来源地址/网段追加列表（支持 IP 与 CIDR）：节点间通过 NAT/多网卡转发时，
     * 节点注册的 host 解析不到真实来源地址，可用该项显式补充可信代理
     */
    public static final String PROXY_CLUSTER_IP_LIST = "open-loom.proxy.cluster-ip-list";
    /**
     * 追加内网网段（JSON 数组，支持 IP 与 CIDR）：内置保留段之外的部署自有网段，用于超管内网访问判定
     */
    public static final String SECURITY_INTERNAL_CIDRS = "open-loom.security.internal-cidrs";
    /**
     * 是否允许移动端账号密码登录
     */
    public static final String ALLOW_MOBILE_PWD_LOGIN = "open-loom.login.allow-mobile-pwd-login";
    /**
     * 受限待办（外部OA待办链接免登）会话有效期（秒），每次请求滑动续期
     */
    public static final String TODO_SESSION_TIMEOUT = "open-loom.login.todo.session-timeout";
    /**
     * 受限待办票据HMAC签名密钥，未配置则待办链接功能不可用
     */
    public static final String TODO_TICKET_SECRET = "open-loom.login.todo.secret";
    /**
     * 受限待办会话可访问接口路径白名单（逗号分隔，配置即全集，默认值见 app.yml）
     */
    public static final String TODO_PATH_WHITELIST = "open-loom.login.todo.path-whitelist";
    /**
     * 强制修改密码会话可访问接口路径白名单（逗号分隔，全量替换默认值）
     */
    public static final String CHANGE_PWD_PATH_WHITELIST = "open-loom.login.change-pwd-whitelist";
    /**
     * 分享读接口路径白名单（逗号分隔，命中后才建立分享上下文）
     */
    public static final String SHARE_READ_PATH_WHITELIST = "open-loom.login.share-read-whitelist";
    /**
     * 分享写接口路径白名单（逗号分隔，默认空集表示分享页只读）
     */
    public static final String SHARE_WRITE_PATH_WHITELIST = "open-loom.login.share-write-whitelist";
    /**
     * 脚本执行超时全局兜底值（毫秒），场景级键缺失时生效，再缺失则用场景内置默认
     */
    public static final String SCRIPT_TIMEOUT = "open-loom.script.timeout";
    /**
     * 业务脚本执行超时（毫秒），默认10000
     */
    public static final String SCRIPT_TIMEOUT_BIZ = "open-loom.script.timeout.biz";
    /**
     * API连接器请求/响应脚本执行超时（毫秒），默认3000
     */
    public static final String SCRIPT_TIMEOUT_API = "open-loom.script.timeout.api";
    /**
     * 动态API脚本执行超时（毫秒），默认3000
     */
    public static final String SCRIPT_TIMEOUT_DY_API = "open-loom.script.timeout.dy-api";
    /**
     * 手写SQL动态接口单次返回行数上限（默认10000；匿名/非超管请求再下调至1000），0或缺失按默认
     */
    public static final String DY_API_MAX_ROWS = "open-loom.dyapi.max-rows";
    /**
     * 定时任务脚本执行超时（毫秒），默认300000
     */
    public static final String SCRIPT_TIMEOUT_TASK = "open-loom.script.timeout.task";
    /**
     * 配置项校验脚本执行超时（毫秒），默认3000
     */
    public static final String SCRIPT_TIMEOUT_CONFIG = "open-loom.script.timeout.config";
    /**
     * 查询脚本执行超时（毫秒），默认3000
     */
    public static final String SCRIPT_TIMEOUT_QUERY = "open-loom.script.timeout.query";
    /**
     * 数据处理流脚本执行超时（毫秒），默认30000
     */
    public static final String SCRIPT_TIMEOUT_DATAFLOW = "open-loom.script.timeout.dataflow";
    /**
     * 脚本类访问白名单追加项（逗号分隔，精确类名或包前缀"x.y.*"），仅可在静态基线之上追加放行、不可删减
     */
    public static final String SCRIPT_WHITELIST_EXTRA = "open-loom.script.whitelist.extra";
    /**
     * 脚本编译产物分代开关：true=按脚本记录分代并允许旧代回收；false=退回单加载器轮换
     */
    public static final String SCRIPT_GENERATION_ENABLED = "open-loom.script.generation.enabled";
    /**
     * 脚本代次数量上限，超限按最久未用淘汰（默认2048）
     */
    public static final String SCRIPT_MAX_GENERATIONS = "open-loom.script.max-generations";
    /**
     * 行为验证码总开关（灰度），关闭时验证码闸门整体旁路
     */
    public static final String CAPTCHA_ENABLED = "open-loom.captcha.enabled";
    /**
     * 行为验证码校验通过后发放的一次性凭证有效期（秒）
     */
    public static final String CAPTCHA_TOKEN_EXPIRE = "open-loom.captcha.token-expire";
    /**
     * 滑块验证码位置容错率（0~1），越小越严格
     */
    public static final String CAPTCHA_TOLERANT = "open-loom.captcha.tolerant";
    /**
     * 登录失败累计达到该次数后强制要求验证码
     */
    public static final String CAPTCHA_AFTER_FAIL_COUNT = "open-loom.captcha.after-fail-count";
    /**
     * 超管绑定登录令牌（TOTP）时待确认密钥的有效期（秒）
     */
    public static final String TOTP_BIND_EXPIRE = "open-loom.login.totp.bind-expire";
    /**
     * 登录风控总开关
     */
    public static final String RISK_ENABLED = "open-loom.risk.enabled";
    /**
     * 风控失败计数的滑动窗口时长（分钟）
     */
    public static final String RISK_WINDOW_MINUTES = "open-loom.risk.window-minutes";
    /**
     * 风险分权重：账号失败次数
     */
    public static final String RISK_WEIGHT_ACCOUNT = "open-loom.risk.weight-account";
    /**
     * 风险分权重：IP失败次数
     */
    public static final String RISK_WEIGHT_IP = "open-loom.risk.weight-ip";
    /**
     * 风险分权重：设备尝试账号数
     */
    public static final String RISK_WEIGHT_DEVICE = "open-loom.risk.weight-device";
    /**
     * 触发验证码的风险分阈值
     */
    public static final String RISK_CAPTCHA_SCORE = "open-loom.risk.captcha-score";
    /**
     * 撞库告警阈值：同一IP在窗口内的失败次数
     */
    public static final String RISK_STUFFING_IP_THRESHOLD = "open-loom.risk.stuffing-ip-threshold";
    /**
     * 撞库告警阈值：同一设备在窗口内尝试的账号数
     */
    public static final String RISK_STUFFING_DEV_THRESHOLD = "open-loom.risk.stuffing-dev-threshold";
    /**
     * 弱口令检测总开关（登录成功路径告警 + 改密/设密源头阻断）
     */
    public static final String WEAK_PWD_CHECK = "open-loom.login.weak-pwd-check";
    /**
     * 自定义弱口令（逗号分隔，与内置字典合并生效）
     */
    public static final String WEAK_PWD_CUSTOM = "open-loom.login.weak-pwd-custom";
    /**
     * AI 本实例内存索引句柄上限（超过按LRU淘汰，淘汰仅释放内存，索引快照仍在文件服务中）
     */
    public static final String AI_INDEX_MAX_INDEXES = "open-loom.ai.index.max-indexes";
    /**
     * AI 单知识库参与索引的块数上限（超过后回退全量暴力精确检索并告警）
     */
    public static final String AI_INDEX_MAX_CHUNKS = "open-loom.ai.index.max-chunks";
    /**
     * AI 索引构建临时目录（可选，默认使用系统临时目录）
     */
    public static final String AI_INDEX_TMP_DIR = "open-loom.ai.index.tmp-dir";
    /**
     * AI 文档编码任务并发上限
     */
    public static final String AI_ENCODE_MAX_CONCURRENT = "open-loom.ai.encode.max-concurrent";
    /**
     * AI 知识库文档上传大小上限（MB）
     */
    public static final String AI_DOC_MAX_SIZE_MB = "open-loom.ai.doc.max-size-mb";
    /**
     * AI 单个文档抽取图片数量上限（超限跳过并记警告）
     */
    public static final String AI_DOC_MAX_IMAGES = "open-loom.ai.doc.max-images";
    /**
     * AI 上游请求连接超时（毫秒，默认 10000）：未配置接口客户端或客户端超时配成0（OkHttp语义为不限）时的兜底值
     */
    public static final String AI_UPSTREAM_CONNECT_TIMEOUT_MS = "open-loom.ai.upstream.connect-timeout-ms";
    /**
     * AI 上游请求读超时（毫秒，默认 180000）：同连接超时兜底口径，0 不表示无限
     */
    public static final String AI_UPSTREAM_READ_TIMEOUT_MS = "open-loom.ai.upstream.read-timeout-ms";
    /**
     * AI 上游请求整体调用超时（毫秒，默认 600000）：同连接超时兜底口径，0 不表示无限
     */
    public static final String AI_UPSTREAM_CALL_TIMEOUT_MS = "open-loom.ai.upstream.call-timeout-ms";
    /**
     * AI 流式对话空闲超时（毫秒，默认 120000）：超过该时长上游无任何事件即判定模型无响应并中断
     */
    public static final String AI_CHAT_IDLE_TIMEOUT_MS = "open-loom.ai.chat.idle-timeout-ms";
    /**
     * Excel 导入文件字节上限（默认 20MB）：按实际读取字节计数（与 xls 同一计量口径），超限拒绝导入
     */
    public static final String EXCEL_MAX_BYTES = "open-loom.excel.max-bytes";
    /**
     * Excel 导入行数上限（默认 100 万）：读取过程中超限主动中断并报错
     */
    public static final String EXCEL_MAX_ROWS = "open-loom.excel.max-rows";
    /**
     * Excel 压缩包条目数上限（默认 10000）：解析前读中央目录校验，超限拒绝导入
     */
    public static final String EXCEL_MAX_ZIP_ENTRIES = "open-loom.excel.max-zip-entries";
    /**
     * Excel 压缩包单条目解压后大小上限（字节，默认 256MB）
     */
    public static final String EXCEL_MAX_ENTRY_BYTES = "open-loom.excel.max-entry-bytes";
    /**
     * Excel 压缩包总解压大小上限（字节，默认 512MB）
     */
    public static final String EXCEL_MAX_UNCOMPRESSED_BYTES = "open-loom.excel.max-uncompressed-bytes";
    /**
     * Excel 压缩包压缩比上限（默认 100）：解压后大小/压缩后大小超过该值视为疑似压缩炸弹
     */
    public static final String EXCEL_MAX_EXPAND_RATIO = "open-loom.excel.max-expand-ratio";
    /**
     * Excel 共享字符串表条目数上限（默认 100 万）：解析前按计数校验，超限拒绝导入
     */
    public static final String EXCEL_MAX_SHARED_STRINGS = "open-loom.excel.max-shared-strings";
    /**
     * 业务查询慢查询阈值（毫秒，默认 3000）：模型方式成功但耗时达到该值的查询落运行日志
     */
    public static final String QUERY_SLOW_MS = "open-loom.biz.query.slow-ms";
    /**
     * 业务数据导出行数上限（默认 10000）：平台硬上限，与方案配置、请求上限取小
     */
    public static final String BIZ_EXPORT_MAX_ROWS = "open-loom.biz.export.max-rows";
    /**
     * 字段计算留痕保留天数（天，默认 30）：按留痕创建时间清理过期记录，为0表示永久保留
     */
    public static final String BIZ_CALC_TRACE_EXP = "open-loom.biz.calc.trace-exp";
    /**
     * 正式区配置冻结开关（默认 false）：为 true 时拒绝一切对业务配置（同步对象清单）的本地写入，
     * 配置变更唯一来源是测试区同步。部署级开关，不提供界面切换
     */
    public static final String CONFIG_FREEZE = "open-loom.config.freeze";
    /**
     * 雪花ID机器位起始值（默认 0，集群模式从该值顺位抢号；单机模式取大于 0 的值，未配置时为 1）。
     * 正式区建议配置 128、测试区保持 0，使两套环境机器位段不重叠
     */
    public static final String ID_WORKER_MIN = "open-loom.id.worker-min";
    /**
     * 雪花ID机器位结束值（默认 255，集群模式抢号到此值后不再向上尝试）
     */
    public static final String ID_WORKER_MAX = "open-loom.id.worker-max";
    /**
     * 数据处理流物化行数上限（默认 50000）：关联、聚合、排序、行列转换节点需整份读入内存，
     * 超过该行数直接报错而非截断
     */
    public static final String DATAFLOW_MATERIALIZE_MAX_ROWS = "open-loom.dataflow.materialize-max-rows";
    /**
     * 数据处理流物化数据量上限（MB，默认 32 即 32MB，支持小数）：与行数上限共同约束内存型节点
     */
    public static final String DATAFLOW_MATERIALIZE_MAX_MB = "open-loom.dataflow.materialize-max-bytes";
    /**
     * 数据处理流连线通道队列容量（批，默认 4，建议 2~8）：批大小取决于上游数据——数据库读取节点为
     * 节点属性「抓取批量」，内存型数据由引擎按内部批次切分；容量越小内存越省、背压越强
     */
    public static final String DATAFLOW_EDGE_QUEUE_CAPACITY = "open-loom.dataflow.edge-queue-capacity";
    /**
     * 数据处理流连线停滞告警阈值（秒，默认 0=关闭，生产建议 1800）：下游长时间不取数时仅告警日志，不中断运行
     */
    public static final String DATAFLOW_EDGE_STALL_SECONDS = "open-loom.dataflow.edge-stall-seconds";
    /**
     * 数据处理流取消收尾宽限（秒，默认 5）：取消/失败后等待节点线程自行退出的上限，超时强制中断
     */
    public static final String DATAFLOW_CANCEL_GRACE_SECONDS = "open-loom.dataflow.cancel-grace-seconds";
    /**
     * 数据处理流写节点分段提交行数（默认 0=整条流一次提交）：大于 0 时每写入 N 行提交一次事务，
     * 避免百万行级长事务；失败时已提交段不回滚，仅回滚当前未提交段。数据库输出节点可在节点属性中
     * 单独设置「分段提交行数」，节点设置优先，未配置时使用该值
     */
    public static final String DATAFLOW_WRITE_COMMIT_ROWS = "open-loom.dataflow.write-commit-rows";
    /**
     * 数据处理流运行级总超时（秒，默认 1800 即 30 分钟，0 或非正数按默认值处理）：
     * 超过该时长仍未结束的运行整体中止并标记失败，避免节点卡死导致运行记录与线程永久滞留
     */
    public static final String DATAFLOW_RUN_TIMEOUT_SECONDS = "open-loom.dataflow.run-timeout-seconds";
    /**
     * 数据处理流运行记录保留天数（天，默认 7）：按运行实例创建时间清理运行实例及其节点记录、运行日志，
     * 关联的样例与输出正文文件同口径另加缓冲后由过期文件任务回收；为0表示永久保留
     */
    public static final String DATAFLOW_RUN_EXP = "open-loom.dataflow.run-exp";
    /**
     * 数据处理流异步运行线程数：API 入口异步运行时的执行线程数，缺省按 CPU 核数自动计算，超过内部上限按上限处理
     */
    public static final String DATAFLOW_ASYNC_POOL_SIZE = "open-loom.dataflow.async-pool-size";
    /**
     * 数据处理流异步运行队列容量：异步运行线程池的有界队列容量，队列满时新任务直接拒绝并按繁忙返回，超过内部上限按上限处理
     */
    public static final String DATAFLOW_ASYNC_QUEUE_CAPACITY = "open-loom.dataflow.async-queue-capacity";
    /**
     * 数据处理流写节点排队超时（秒）：写节点等待互斥许可的超时，超时按节点失败结束，避免无限排队
     */
    public static final String DATAFLOW_WRITE_LOCK_TIMEOUT_SECONDS = "open-loom.dataflow.write-lock-timeout-seconds";

    /**
     * 是否采集系统监控数据
     */
    public static final String MONITOR_ENABLED = "open-loom.monitor.enabled";
    /**
     * 系统监控采样保留天数（天），为0则永不过期
     */
    public static final String MONITOR_KEEP_DAYS = "open-loom.monitor.keepDays";
    /**
     * 流程消息已读保留天数（天），默认 30：清理工作流自动推送且接收人已读超过该天数的消息，
     * 未读消息与人工发送的通知不受影响；为0表示不清理
     */
    public static final String NOTICE_FLOW_READ_EXP = "open-loom.notice.flowReadExp";
    /**
     * MCP 端点允许的浏览器来源（Origin，逗号分隔）。浏览器发起跨域请求时按该清单校验，
     * 非浏览器客户端无 Origin 头不受限制；未配置时不做 Origin 校验
     */
    public static final String MCP_ALLOWED_ORIGINS = "open-loom.mcp.allowed-origins";
    /**
     * MCP 在线会话无请求存活时间（秒），默认 1800
     */
    public static final String MCP_SESSION_TTL = "open-loom.mcp.session-ttl";
    /**
     * 消息推送默认厂商，未配置时使用 WORK_WECHAT
     */
    public static final String MSG_DEFAULT_PROVIDER = "open-loom.msg.default-provider";
    /**
     * 缓存回填锁的等待超时（秒），默认 30：超时即降级为直接执行业务方法，
     * 应与业务自身的超时时间对齐，避免慢方法把同键并发请求串成长队
     */
    public static final String CACHE_LOCK_WAIT_SECONDS = "open-loom.cache.lock-wait-seconds";
    /**
     * 外部HTTP请求的响应体大小上限（字节），默认 10485760（10MB），超限直接报错并记录篇幅
     */
    public static final String HTTP_MAX_RESPONSE_BYTES = "open-loom.http.max-response-bytes";
    /**
     * 外部HTTP请求的整体超时（秒，OkHttp callTimeout），默认 30：0表示不限制（仅SSE等流式场景使用）
     */
    public static final String HTTP_CALL_TIMEOUT_SECONDS = "open-loom.http.call-timeout-seconds";
}
