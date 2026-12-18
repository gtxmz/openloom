package com.openloom.core.interceptor;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.ValidMsg;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.IPNotAllowedException;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.exception.NotLoginException;
import com.openloom.common.exception.PermissionException;
import com.openloom.common.utils.*;
import com.openloom.core.annotation.RateLimit;
import com.openloom.core.annotation.RepeatRequest;
import com.openloom.core.annotation.auth.*;
import com.openloom.common.constant.Constants;
import com.openloom.common.constant.HttpStatus;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.kernel.common.FileResult;
import com.openloom.core.kernel.common.MapResult;
import com.openloom.core.kernel.common.StringResult;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.domain.security.RateLimitDim;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.event.ConfigEvent;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.company.ICompanyService;
import com.openloom.core.service.dypage.IDynamicPageService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.impl.security.RateLimitService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.domain.dypage.DynamicPageShareGuard;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Action;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.DownloadedFile;
import org.noear.solon.core.handle.Handler;
import org.noear.solon.core.route.RouterInterceptor;
import org.noear.solon.core.route.RouterInterceptorChain;
import org.noear.solon.lang.Nullable;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;


/**
 * <a href="https://solon.noear.org/article/502">全局路由拦截器</a>
 * 处理登录认证、权限校验、ip限制、统一接口返回结果
 */
@Component
@XSlf4j
public class GlobalRouterInterceptor implements RouterInterceptor {
    @Inject
    private IConfigService configService;
    @Inject
    private ICacheService cacheService;
    @Inject
    private IEventBusService eventBusService;
    @Inject
    private RateLimitService rateLimitService;
    @Inject
    private IDynamicPageService dynamicPageService;
    @Inject
    private ICompanyService companyService;
    @Inject("${" + ConfigKey.TOKEN_CHECK_IP + "}")
    private Boolean checkIp;
    @Inject("${" + ConfigKey.TOKEN_NAME + "}")
    private String tokenName;

    /**
     * 受限待办会话（LoginType.RESTRICTED）允许访问的接口路径白名单，白名单外接口一律拒绝。
     * 默认清单见 app.yml 的 open-loom.login.todo.path-whitelist，sys_config 可全量覆盖
     */
    private static final String TODO_WHITELIST_KEY = ConfigKey.TODO_PATH_WHITELIST;

    /**
     * 强制修改密码会话（登录时判定命中）允许访问的接口路径白名单，白名单外接口一律以606拒绝
     */
    private static final String CHANGE_PWD_WHITELIST_KEY = ConfigKey.CHANGE_PWD_PATH_WHITELIST;

    /**
     * 分享身份识别路径集合（精确路径）：带分享标识的请求命中后才建立分享上下文；
     * 页面未开启分享时一律以607拒绝（fail-closed），不回落普通权限；
     * 读接口的实际数据范围由Controller层按页面schema声明集（ShareGrants）收敛
     */
    private static final String SHARE_READ_WHITELIST_KEY = ConfigKey.SHARE_READ_PATH_WHITELIST;

    /**
     * 分享页内的写接口子集：分享页默认只读，不配置则不放行任何业务写接口（含附件上传/删除）
     */
    private static final String SHARE_WRITE_WHITELIST_KEY = ConfigKey.SHARE_WRITE_PATH_WHITELIST;

    /**
     * 白名单解析缓存时长（秒）：配置变更事件未覆盖到（如直接改库未发事件）时，最迟该时长后重新解析
     */
    private static final int WHITELIST_CACHE_SECONDS = 60;

    /**
     * 受缓存的路径白名单配置键集合：配置变更事件按 key 精确清理对应缓存项
     */
    private static final Set<String> WHITELIST_KEYS = Set.of(TODO_WHITELIST_KEY, CHANGE_PWD_WHITELIST_KEY,
            SHARE_READ_WHITELIST_KEY, SHARE_WRITE_WHITELIST_KEY);

    /**
     * 路径白名单解析缓存（配置键 → 解析结果+过期时间）：白名单在每个请求上被多处使用（分享/改密/受限待办），
     * 原先每次 split 一遍逗号分隔串，属纯重复计算
     */
    private static final Map<String, CachedWhitelist> WHITELIST_CACHE = new ConcurrentHashMap<>();

    /**
     * IP 白名单正则编译缓存容量上限：超限时整体清空（IP 白名单配置项数量很少，简单容量控制即可，
     * 既避免无界增长，也不需要引入额外 LRU 结构）
     */
    private static final int IP_PATTERN_CACHE_MAX = 256;

    /**
     * IP 白名单正则编译缓存（正则文本 → Pattern）：hutool PatternPool 为弱引用键，每次调用都会重新编译
     */
    private static final Map<String, Pattern> IP_PATTERN_CACHE = new ConcurrentHashMap<>();

    /**
     * 正则编译失败的占位模式（空负向前瞻，永不匹配）：与「白名单正则非法即拒绝」的语义一致，
     * 同时避免每次请求都为坏正则重复触发编译异常
     */
    private static final Pattern NEVER_MATCH_PATTERN = Pattern.compile("(?!)");

    /**
     * 路径白名单缓存项
     *
     * @param paths    解析后的路径集合（不可变，供多线程共享）
     * @param expireAt 过期时间（毫秒时间戳）
     */
    private record CachedWhitelist(Set<String> paths, long expireAt) {
    }


    @Init
    public void init() {
        eventBusService.subscribe(ConfigEvent.class, message -> {
            var e = message.data();
            if (e.key().equals(ConfigKey.TOKEN_CHECK_IP)) {
                checkIp = Boolean.parseBoolean(e.value());
            } else if (WHITELIST_KEYS.contains(e.key())) {
                //白名单配置变更：立即清掉该键的解析缓存，不必等 TTL 到期才生效
                WHITELIST_CACHE.remove(e.key());
            }
        });
    }

    @Override
    public void doIntercept(Context ctx, @Nullable Handler mainHandler, RouterInterceptorChain chain) throws Throwable {
        Action action = ctx.action();
        if (action != null) {
            // 心跳请求：与普通请求走同一套token校验，但不续期、不刷新最后操作时间
            if (ctx.uri().getPath().equals(Constants.HEART_BEAT_PATH)) {
                // 无效/过期的token直接按未登录处理，禁止未认证调用心跳
                checkAuth(ctx, true, false);
                // 只刷新最后心跳时间：不改写会话绑定的IP，IP不一致会注销该会话
                AuthSupport.heartbeat(getToken(ctx));
                //获取系统配置的最新的前端版本号
                var version = configService.getLong(ConfigKey.FRONTEND_VERSION);
                //获取请求中的版本号，没有则为0
                long versionInHead = 0L;
                try {
                    versionInHead = Long.parseLong(ctx.header("codeversion"));
                } catch (Exception _) {
                }
                //如果请求中的版本号低于设定的版本号，则返回code600，提示前端更新
                if (version != null && version > versionInHead) {
                    ctx.render(new ApiResult(HttpStatus.NEED_UPDATE, null));
                    ctx.setHandled(true);
                    return;
                }
                chain.doIntercept(ctx, mainHandler);
                return;
            }
            AuthIgnore authIgnore = BeanUtils.getAnnoFromContext(ctx, AuthIgnore.class);
            // 解析分享访问上下文：匿名访问可分享动态页面时白名单接口豁免登录校验（须先于checkAuth，否则无token直接401）
            var sharePageId = resolveSharePageId(ctx);
            // 检查登录认证情况
            checkAuth(ctx, authIgnore == null && sharePageId == null);
            if (sharePageId != null) {
                // 建立分享上下文并注入页面所属公司（动态页面为平台级资源无租户列，取默认公司；登录态下覆盖其compId使数据口径一致）
                AuthSupport.setShareContext(sharePageId);
                var defaultComp = companyService.getDefaultCompany();
                if (defaultComp != null) {
                    AuthSupport.setCompId(defaultComp.getId());
                }
                // 分享写接口叠加限流（IP+设备维度）
                if (pathWhitelist(SHARE_WRITE_WHITELIST_KEY).contains(ctx.uri().getPath())) {
                    rateLimitService.check(RateLimitScene.SHARE_SUBMIT,
                            new RateLimitDim[]{RateLimitDim.IP, RateLimitDim.DEVICE});
                }
            }
            // 强制修改密码会话仅允许访问白名单内的接口
            if (authIgnore == null) {
                checkMustChangePwd(ctx);
            }
            // 受限待办会话仅允许访问白名单内的接口
            if (authIgnore == null) {
                checkTodoPath(ctx);
            }
            // 检查权限（分享上下文跳过：可访问范围已由路径白名单+Controller层声明集校验收窄）
            if (sharePageId == null) {
                checkPermission(ctx);
            }
            // 检查IP限制
            IpLimit ipLimit = BeanUtils.getAnnoFromContext(ctx, IpLimit.class);
            if (ipLimit != null && StringUtils.isNotEmpty(ipLimit.value())) {
                // 以注解中配置的值为key获取对应的配置值（配置文件或数据库中的，以数据库为准）
                checkIpAllowed(configService.getString(ipLimit.value()), ContextUtils.getIp(), ipLimit.strict());
            }
            // 检查令牌桶限流（IP/设备维度，被限流时抛出429业务异常；账号维度由服务内代码式检查）
            var rateLimit = BeanUtils.getAnnoFromContext(ctx, RateLimit.class);
            if (rateLimit != null) {
                rateLimitService.check(rateLimit.scene(), rateLimit.dims());
            }
            // 检查是否要校验重复提交
            var repeatRequest = BeanUtils.getAnnoFromContext(ctx, RepeatRequest.class);
            if (repeatRequest != null) {
                var hash = HashUtils.md5(getToken(ctx) + ctx.path() + ctx.method() + ctx.paramMap() + ctx.body());
                //原子占用（SET NX）判定首次请求，多节点并发提交只允许一方通过
                int ttlSeconds = Math.max(1, (repeatRequest.interval() + 999) / 1000);
                if (!cacheService.setIfAbsent("RepeatRequest:" + hash, hash, ttlSeconds)) {
                    ctx.render(ApiResult.error(StringUtils.isEmpty(repeatRequest.message()) ? "请勿重复提交请求" : repeatRequest.message()));
                    ctx.setHandled(true);
                    return;
                }
            }
            chain.doIntercept(ctx, mainHandler);
        }
    }

    /**
     * 提交结果（ render 执行前调用）不要做太复杂的事情
     */
    @Override
    public Object postResult(Context ctx, @Nullable Object result) {
        return switch (result) {
            case null -> {
                if (!ctx.getHandled()) {
                    yield ApiResult.ok();
                } else {
                    yield null;
                }
            }// 返回null则默认包装成{"code":200}
            case Throwable throwable -> throwable;// 异常向上抛出，最终会被GlobalFilter包装成ApiResult
            case DownloadedFile downloadedFile -> downloadedFile;// 下载文件接口不做包装
            case File file -> file;// 下载文件接口不做包装
            case String s -> ApiResult.ok("操作成功", s);// 字符串默认包装到ApiResult的data字段中
            case ApiResult apiResult -> apiResult;// 默认的格式，直接返回
            case MapResult customMapResult -> customMapResult;// 自定义的Map类型的返回值，不做包装
            case StringResult customStringResult -> customStringResult.result();// 自定义的字符串类型的返回值，不做包装
            case FileResult fileResult -> {
                String type = fileResult.type() == null ? "application/octet-stream" : fileResult.type().contentType();
                ctx.headerSet("content-type", type);
                if (StringUtils.isNotEmpty(fileResult.name())) {
                    ctx.charset("utf-8");
                    // 这里URLEncoder.encode可以防止中文乱码
                    var fileName = URLEncoder.encode(fileResult.name(), StandardCharsets.UTF_8).replaceAll("\\+", "%20");
                    ctx.headerAdd("Content-disposition", "attachment;filename*=utf-8''" + fileName);
                }
                ctx.output(fileResult.content());
                ctx.setHandled(true);
                yield null;
            }
            default -> ApiResult.ok(result);// 其他的类型，统一包装到ApiResult的data字段中
        };
    }

    /**
     * 解析配置中的逗号分隔路径白名单；未配置时为空集（fail-closed：不命中任何路径）。
     * 解析结果按配置键缓存 {@value #WHITELIST_CACHE_SECONDS} 秒，命中期间不再读取配置也无重复 split
     *
     * @param key 配置键
     * @return 路径集合（去空白，已去重，不可变）
     */
    private Set<String> pathWhitelist(String key) {
        var now = System.currentTimeMillis();
        var cached = WHITELIST_CACHE.get(key);
        if (cached != null && cached.expireAt() > now) {
            return cached.paths();
        }
        var value = configService.getString(key);
        var paths = parseWhitelist(value);
        WHITELIST_CACHE.put(key, new CachedWhitelist(paths,
                now + TimeUnit.SECONDS.toMillis(WHITELIST_CACHE_SECONDS)));
        return paths;
    }

    /**
     * 解析逗号分隔的路径白名单文本（去空白、去空项、去重）
     *
     * @param value 配置值，可为空
     * @return 路径集合（未配置时为空集，不可变）
     */
    private static Set<String> parseWhitelist(String value) {
        if (StringUtils.isEmpty(value)) {
            return Set.of();
        }
        var result = new LinkedHashSet<String>();
        for (var item : value.split(",")) {
            var path = item.trim();
            if (!path.isEmpty()) {
                result.add(path);
            }
        }
        return Collections.unmodifiableSet(result);
    }

    /**
     * 按白名单正则判定客户端IP是否放行。
     * 非严格模式沿用登录IP限制语义：未配置即不限制，回环地址无条件放行；
     * 严格模式供免登录接口使用：白名单缺失、IP不可解析、正则不匹配一律拒绝，
     * 回环地址也须命中白名单，否则经代理伪造X-Forwarded-For为127.0.0.1即可绕过
     *
     * @param config 白名单正则，可为空
     * @param ip     客户端IP，可为空
     * @param strict 是否严格模式
     */
    static void checkIpAllowed(String config, String ip, boolean strict) {
        if (strict) {
            if (StringUtils.isEmpty(config) || StringUtils.isEmpty(ip) || !ipMatches(config, ip)) {
                throw new IPNotAllowedException();
            }
            return;
        }
        if (StringUtils.isNotEmpty(ip) && StringUtils.isNotEmpty(config) && !ipMatches(config, ip)
                && !IpUtils.isLoopback(ip)) {
            throw new IPNotAllowedException();
        }
    }

    /**
     * 白名单正则匹配客户端IP（走编译缓存）：与 hutool {@code ReUtil.isMatch(regex, ip)} 语义一致，
     * 即 {@code Pattern.DOTALL} 标志 + 全串匹配；正则为空视为全匹配（调用方已先行判空）
     *
     * @param regex 白名单正则
     * @param ip    客户端IP
     * @return 是否匹配
     */
    private static boolean ipMatches(String regex, String ip) {
        return ipPattern(regex).matcher(ip).matches();
    }

    /**
     * 取白名单正则的编译结果（{@value #IP_PATTERN_CACHE_MAX} 项容量上限，超限整体清空后重建）。
     * 正则非法时返回永不匹配的占位模式：与「白名单非法即拒绝」同口径，且不会每次请求重复抛编译异常
     *
     * @param regex 白名单正则
     * @return 编译后的正则模式
     */
    private static Pattern ipPattern(String regex) {
        var cached = IP_PATTERN_CACHE.get(regex);
        if (cached != null) {
            return cached;
        }
        Pattern pattern;
        try {
            pattern = Pattern.compile(regex, Pattern.DOTALL);
        } catch (PatternSyntaxException e) {
            log.warn("IP白名单正则非法，按不匹配处理：{}，原因：{}", regex, e.getDescription());
            pattern = NEVER_MATCH_PATTERN;
        }
        if (IP_PATTERN_CACHE.size() >= IP_PATTERN_CACHE_MAX) {
            IP_PATTERN_CACHE.clear();
        }
        IP_PATTERN_CACHE.put(regex, pattern);
        return pattern;
    }

    /**
     * token认证
     *
     * @param ctx      http请求上下文
     * @param throwsEx 认证失败时是否需要抛出未登录的异常
     */
    protected void checkAuth(Context ctx, boolean throwsEx) {
        checkAuth(ctx, throwsEx, true);
    }

    /**
     * token认证
     *
     * @param ctx      http请求上下文
     * @param throwsEx 认证失败时是否需要抛出未登录的异常
     * @param renew    是否续期并刷新最后操作时间；心跳传false（心跳只维护lastHeartbeatTime，不得替会话续命）
     */
    protected void checkAuth(Context ctx, boolean throwsEx, boolean renew) {
        var token = getToken(ctx);
        var cachedTokenInfo = StringUtils.isEmpty(token) ? null : AuthSupport.getTokenInfo(token);
        // 如果token为空或者token已失效，则根据throwsEx判断是否要抛出未登录的异常
        if (cachedTokenInfo == null) {
            if (!throwsEx) {
                return;
            }
            throw new NotLoginException();
        }
        if (renew) {
            // 给token续期，同时将userInfo、tokenInfo、compId设置到ThreadLocal中，减少缓存读取次数
            AuthSupport.renewToken(token, cachedTokenInfo, throwsEx);
        } else {
            // 不续期路径（心跳）：复用同一套token校验，只把会话放入本线程上下文，不写缓存、不改TTL
            if (!AuthSupport.checkSessionAlive(token, cachedTokenInfo, throwsEx)) {
                return;
            }
            //与续期路径一致地注入租户上下文，保证后续日志与注销事件可用
            AuthSupport.setCompId(cachedTokenInfo.getCompId());
            AuthSupport.holdTokenInfo(cachedTokenInfo);
            if (AuthSupport.getUserInfo() == null) {
                // 用户信息已失效（账号被删除或已注销），会话视为无效
                AuthSupport.logout(token);
                if (!throwsEx) {
                    return;
                }
                throw new NotLoginException();
            }
        }
        var userInfo = AuthSupport.getUserInfo();
        //超级管理员只能在内网访问
        if (userInfo != null && userInfo.isSuperAdmin()) {
            var ip = ContextUtils.getIp();
            if (StringUtils.isNotEmpty(ip) && !IpUtils.isInternalIP(ip)) {
                //记录判定所用IP（X-Forwarded-For解析后的结果）与生效网段，便于反向代理/CGNAT场景定位误判
                log.warn("超管访问被拒绝（仅允许内网）：判定IP={}，未命中任何内网网段；当前生效网段={}（可用 {} 追加）",
                        ip, IpUtils.internalCidrLabels(), ConfigKey.SECURITY_INTERNAL_CIDRS);
                throw new NotAllowedException("当前用户只被允许内网访问");
            }
        }
        var tokenInfo = AuthSupport.getTokenInfo();
        AssertUtils.notNull(tokenInfo, new NotLoginException());
        var currentIp = ContextUtils.getIp();
        // 如果配置了需要校验IP并且当前访问者的IP与tokenInfo中的不一样则认为token无效，仅针对PC端，移动端即便配置了要校验IP也会忽略
        if (checkIp && !StringUtils.isSame(tokenInfo.getIp(), currentIp) && tokenInfo.getLoginType() == LoginType.PC) {
            log.warn("ip与token不匹配");
            AuthSupport.logout(token);
            if (!throwsEx) {
                return;
            }
            throw new NotLoginException();
        }
        var ipAllowedList = tokenInfo.getIpAllowedList();
        if (ListUtils.isNotEmpty(ipAllowedList)) {
            if (!ipAllowedList.contains(currentIp)) {
                if (!LoginType.API.equals(tokenInfo.getLoginType())) {
                    AuthSupport.logout(token);
                }
                if (!throwsEx) {
                    return;
                }
                throw new IPNotAllowedException("您所使用的token不允许当前IP访问");
            }
        }
        // 延长客户端cookies中token的有效期（受限待办会话按其专用超时设置，避免cookie比缓存中的token更长寿）
        var cookieTimeout = LoginType.RESTRICTED.equals(tokenInfo.getLoginType()) ? AuthSupport.getTodoSessionTimeout() : configService.getInteger(ConfigKey.TOKEN_TIMEOUT);
        ContextUtils.setCookieStrict(Context.current(), tokenName, token, cookieTimeout);
    }

    /**
     * 检查权限
     *
     * @param ctx http请求上下文
     */
    protected void checkPermission(Context ctx) {
        // 检查权限按钮
        var authPerm = BeanUtils.getAnnoFromContext(ctx, AuthPerm.class);
        if (authPerm != null && StringUtils.isNotEmpty(authPerm.value())) {
            var hasPerm = AuthSupport.hasPerm(authPerm.value());
            if (!hasPerm) {
                throw new PermissionException(authPerm.value());
            }
        }
        // 检查角色权限
        var rolePerm = BeanUtils.getAnnoFromContext(ctx, AuthRole.class);
        if (rolePerm != null && StringUtils.isNotEmpty(rolePerm.value())) {
            var hasRole = AuthSupport.hasRole(rolePerm.value());
            if (!hasRole) {
                throw new PermissionException(rolePerm.value());
            }
        }
    }

    /**
     * 强制修改密码会话（登录时判定命中）接口白名单校验：白名单外接口一律以606拒绝，前端据此弹强制修改密码框
     *
     * @param ctx http请求上下文
     */
    protected void checkMustChangePwd(Context ctx) {
        var tokenInfo = AuthSupport.getTokenInfo();
        if (tokenInfo == null || !Boolean.TRUE.equals(tokenInfo.getMustChangePwd())) {
            return;
        }
        if (pathWhitelist(CHANGE_PWD_WHITELIST_KEY).contains(ctx.uri().getPath())) {
            return;
        }
        throw new BusinessException(HttpStatus.NEED_CHANGE_PWD, ValidMsg.MUST_CHANGE_PWD);
    }

    /**
     * 受限待办会话（LoginType.RESTRICTED）接口白名单校验：白名单取自配置项
     * open-loom.login.todo.path-whitelist（逗号分隔，默认清单见 app.yml），白名单外抛出无权限异常
     *
     * @param ctx http请求上下文
     */
    protected void checkTodoPath(Context ctx) {
        var tokenInfo = AuthSupport.getTokenInfo();
        if (tokenInfo == null || !LoginType.RESTRICTED.equals(tokenInfo.getLoginType())) {
            return;
        }
        if (pathWhitelist(TODO_WHITELIST_KEY).contains(ctx.uri().getPath())) {
            return;
        }
        throw new NotAllowedException("受限待办会话无权访问该接口");
    }

    /**
     * 解析分享访问上下文：读取分享页面ID（优先请求头，文件预览/下载类直连URL无法携带请求头时从查询参数兜底），
     * 仅当路径命中白名单且页面真实开启免登录分享（存在、启用、分享开关开、免登录、非文件夹）时返回页面ID；
     * 页面不存在、已停用、未开启分享或为文件夹时抛607（fail-closed，分享通道整体关闭）
     *
     * @param ctx http请求上下文
     * @return 分享动态页面ID；非分享请求或分享需登录时为null
     * @throws BusinessException 页面不存在、已停用、未开启分享或为文件夹时抛出607
     */
    protected Long resolveSharePageId(Context ctx) {
        if (!pathWhitelist(SHARE_READ_WHITELIST_KEY).contains(ctx.uri().getPath())) {
            return null;
        }
        var raw = ctx.header(Constants.SHARE_PAGE_ID_HEADER);
        if (StringUtils.isEmpty(raw)) {
            raw = ctx.param(Constants.SHARE_PAGE_ID_HEADER);
        }
        if (StringUtils.isEmpty(raw)) {
            return null;
        }
        Long pageId;
        try {
            pageId = Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
        //页面不存在/已停用与分享关闭同口径：抛607而非回落普通请求
        var dto = dynamicPageService.getSharePage(pageId);
        //分享开关关闭必须拒绝而非回落普通请求
        if (DynamicPageShareGuard.requireLogin(dto)) {
            return null;
        }
        return pageId;
    }

    protected String getToken(Context ctx) {
        var tokenInHeader = ctx.header(tokenName);
        return StringUtils.isEmpty(tokenInHeader) ? ctx.cookie(tokenName) : tokenInHeader;
    }
}
