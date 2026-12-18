package com.openloom.core.service.impl.auth;

import com.openloom.core.utils.ContextUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.service.impl.perm.PermCacheSupport;
import com.openloom.core.service.impl.event.LocalEventEntitySupport;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.NoCompIdException;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.exception.NotLoginException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.role.SimpleSysRoleDTO;
import com.openloom.core.domain.security.*;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.event.ConfigEvent;
import com.openloom.core.event.LoginEvent;
import com.openloom.core.service.auth.ITokenService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.company.ICompanyService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.role.IRoleService;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.noear.solon.Solon;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * 认证相关工具类
 */
@XSlf4j
public class AuthSupport {
    private static final ThreadLocal<Long> companyId = new ThreadLocal<>();
    //解析默认公司期间的防重入标记：默认公司带 @Cache，缓存回填锁计算租户前缀时会再次调用 getCompId
    private static final ThreadLocal<Boolean> resolvingDefaultCompany = new ThreadLocal<>();
    private static final ThreadLocal<TokenInfo> localTokenInfo = new ThreadLocal<>();
    private static final ThreadLocal<UserInfo> localUserInfo = new ThreadLocal<>();
    //分享页匿名访问上下文：记录当前请求来自哪个分享动态页面（null表示非分享上下文）
    private static final ThreadLocal<Long> sharePageId = new ThreadLocal<>();
    // 使用时通过读写锁确保了线程安全
    @Getter
    //只允许读取数据不允许增删改的登录类型
    private static final Set<LoginType> readOnlyLoginTypeSet = new CopyOnWriteArraySet<>(List.of(LoginType.SIMULATE));
    @Getter
    //跨线程读写的字段，加volatile确保可见性
    private static volatile Integer tokenTimeout = cfgInt(ConfigKey.TOKEN_TIMEOUT, 10800);
    //token绝对生命周期（秒）：滑动续期只延长过期时间，超过该时长仍强制重新登录
    private static volatile Integer tokenAbsoluteTimeout = cfgInt(ConfigKey.TOKEN_ABSOLUTE_TIMEOUT, 604800);
    @Getter
    //受限待办会话有效期（秒），支持配置热更新
    private static volatile Integer todoSessionTimeout = cfgInt(ConfigKey.TODO_SESSION_TIMEOUT, 1800);
    //普通会话滑动续期阈值：缓存有效期消耗超过 50% 时才重置 TTL，减少每请求写缓存
    private static final double RENEW_RATIO = 0.5D;
    //普通会话最后操作时间落盘间隔（秒）：在线列表展示误差不超过该值
    private static final int OP_TIME_PERSIST_INTERVAL = 60;
    //会话编号摘要算法（在线列表只下发会话编号，不下发token原文）
    private static final String SHA_256 = "SHA-256";
    private static ICacheService cacheService;
    private static ILockService lockService;
    private static ICompanyService companyService;
    private static IRoleService roleService;
    private static IConfigService configService;
    private static ITokenService tokenService;
    private static IPermService permService;

    static {
        try {
            BeanUtils.getBeanAsync(IEventBusService.class, eventBusService -> eventBusService.subscribe(ConfigEvent.class, message -> {
                var e = message.data();
                if (e.key().equals(ConfigKey.TOKEN_TIMEOUT)) {
                    AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                    tokenTimeout = Integer.parseInt(e.value());
                } else if (e.key().equals(ConfigKey.TOKEN_ABSOLUTE_TIMEOUT)) {
                    AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                    tokenAbsoluteTimeout = Integer.parseInt(e.value());
                } else if (e.key().equals(ConfigKey.TODO_SESSION_TIMEOUT)) {
                    AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                    todoSessionTimeout = Integer.parseInt(e.value());
                }
            }));
            BeanUtils.getBeanAsync(ICacheService.class, bean -> cacheService = bean);
            BeanUtils.getBeanAsync(ILockService.class, bean -> lockService = bean);
            BeanUtils.getBeanAsync(ICompanyService.class, bean -> companyService = bean);
            BeanUtils.getBeanAsync(IRoleService.class, bean -> roleService = bean);
            BeanUtils.getBeanAsync(IConfigService.class, bean -> configService = bean);
            BeanUtils.getBeanAsync(ITokenService.class, bean -> tokenService = bean);
            BeanUtils.getBeanAsync(IPermService.class, bean -> permService = bean);
        } catch (RuntimeException e) {
            //无容器环境（如单元测试）跳过订阅与依赖注入，配置取默认值
            log.warn("AuthSupport 静态初始化时容器未就绪，已使用默认配置: {}", e.getMessage());
        }
    }

    /**
     * 读取整型配置（容器未就绪时取默认值）
     *
     * @param key          配置键
     * @param defaultValue 默认值
     * @return 配置值
     */
    private static int cfgInt(String key, int defaultValue) {
        var cfg = Solon.cfg();
        return cfg == null ? defaultValue : cfg.getInt(key, defaultValue);
    }

    /**
     * 用户登录
     *
     * @param userId 用户ID
     * @param type   登录类型
     */
    public static void login(Long userId, LoginType type) {
        if (userId == null) {
            throw new ArgumentException("要登录的用户ID不能为空");
        }
        if (type == null) {
            throw new ArgumentException("登录类型不能为空");
        }
        var tokenInfo = new TokenInfo();
        tokenInfo.setTokenValue(IdUtils.getSimpleUUID());
        tokenInfo.setLoginType(type);
        tokenInfo.setUserId(userId);
        tokenInfo.setIp(ContextUtils.getIp());
        tokenInfo.setLastOpTime(LocalDateTime.now());
        tokenInfo.setLoginTime(LocalDateTime.now());
        tokenInfo.setCompId(getCompId());
        tokenInfo.setBrowser(ContextUtils.getBrowser());
        localTokenInfo.set(tokenInfo);
        saveTokenInfo(tokenInfo.getTokenValue(), tokenInfo, getTokenTimeout());
    }

    /**
     * 用户登录（受限待办重载：token绑定待办任务，RESTRICTED类型的超时取受限会话有效期）
     *
     * @param userId      用户ID
     * @param type        登录类型（应为LoginType.RESTRICTED）
     * @param boundTaskId 绑定的待办任务ID
     */
    public static void login(Long userId, LoginType type, Long boundTaskId) {
        login(userId, type);
        var tokenInfo = localTokenInfo.get();
        tokenInfo.setBoundTaskId(boundTaskId);
        //重存token信息：RESTRICTED类型的超时覆盖为受限会话有效期，其余类型沿用login存入的默认超时
        saveTokenInfo(tokenInfo.getTokenValue(), tokenInfo,
                type == LoginType.RESTRICTED ? getTodoSessionTimeout() : null);
    }

    /**
     * 将指定的用户注销
     *
     * @param userId 用户ID
     * @param type   登录类型
     */
    public static void logout(Long userId, LoginType type) {
        if (userId == null) {
            return;
        }
        if (type == null) {
            return;
        }
        mutateUserInfo(userId, userInfo -> {
            if (userInfo == null) {
                return null;
            }
            var tokens = userInfo.getTokens();
            //如果用户信息里的token列表不为空则遍历删除（用户可能多处登录故而有多个token）
            if (tokens == null || tokens.isEmpty()) {
                return null;
            }
            for (var i = tokens.size() - 1; i >= 0; i--) {
                var token = tokens.get(i);
                var tokenInfo = getTokenInfo(token);//判断下这个token的信息是否还存在，若存在并且类型一致则删除
                if (tokenInfo == null) {
                    tokens.remove(i);
                } else if (tokenInfo.getLoginType().equals(type)) {
                    unindexOnline(tokenInfo);
                    removeInfo(getTokenInfoKey(token));
                    tokens.remove(i);
                }
            }
            return tokens.isEmpty() ? null : userInfo;
        });
        //获取当前用户的token信息
        var tokenInfo = getTokenInfo();
        //若要注销的用户为当前用户，则删除相关本地线程变量
        if (tokenInfo != null && tokenInfo.getUserId().equals(userId)) {
            clear();
        }
    }

    /**
     * 注销指定用户所有应用端的登录信息
     *
     * @param userId 用户ID
     */
    public static void logout(Long userId) {
        for (var type : LoginType.values()) {
            logout(userId, type);
        }
        //用户信息缓存缺失或不完整时按userId兜底清理残留token，确保"全部会话"真正清空
        removeTokensByUserId(userId);
    }

    /**
     * 批量注销指定用户的全端登录信息（批量改密/批量失效场景）
     *
     * @param userIds 用户ID集合
     */
    public static void logout(Collection<Long> userIds) {
        if (ListUtils.isEmpty(userIds)) {
            return;
        }
        for (var userId : userIds) {
            for (var type : LoginType.values()) {
                logout(userId, type);
            }
        }
        if (cacheService == null) {
            return;
        }
        for (var userId : userIds) {
            for (var token : tokensOfUser(userId)) {
                evictTokenInfo(token);
            }
        }
    }

    /**
     * 按用户ID清理所有残留的token记录（sys_auth:token:*）
     *
     * @param userId 用户ID
     */
    private static void removeTokensByUserId(Long userId) {
        if (userId == null || cacheService == null) {
            return;
        }
        for (var token : tokensOfUser(userId)) {
            evictTokenInfo(token);
        }
    }

    /**
     * 用户在各租户下的长期 token 原文（容器未就绪时返回空清单）
     *
     * @param userId 用户ID
     * @return token 清单
     */
    private static List<String> tokensOfUser(Long userId) {
        var service = tokenService;
        return service == null ? List.of() : service.tokensOfUser(userId);
    }

    /**
     * 将当前登录用户注销
     */
    public static void logout() {
        var tokenInfo = getTokenInfo();
        if (tokenInfo != null) {
            logout(tokenInfo.getTokenValue());
            clear();
        }
    }

    /**
     * 将指定token注销
     */
    public static void logout(String token) {
        var tokenInfo = getTokenInfo(token);
        if (tokenInfo != null) {
            var found = new boolean[1];
            var userName = new String[1];
            mutateUserInfo(tokenInfo.getUserId(), userInfo -> {
                if (userInfo == null) {
                    return null;
                }
                found[0] = true;
                userName[0] = userInfo.getUserName();
                var tokens = userInfo.getTokens();
                if (tokens == null || tokens.isEmpty()) {
                    return null;
                }
                tokens.remove(token);
                return tokens.isEmpty() ? null : userInfo;
            });
            if (found[0]) {
                LocalEventEntitySupport.publishAsync(new LoginEvent(getCompIdNotNull(), LoginMethod.LOGOUT, LoginEventType.LOGIN_OUT, userName[0]));
            }
            unindexOnline(tokenInfo);
            removeInfo(getTokenInfoKey(token));
        }
    }

    /**
     * 获取当前登录用户的tokenInfo
     */
    public static TokenInfo getTokenInfo() {
        return localTokenInfo.get();
    }

    /**
     * 根据token查询tokenInfo
     */
    public static TokenInfo getTokenInfo(String token) {
        AssertUtils.notNull(cacheService, "未找到Bean[ICacheService.class]");
        return cacheService.get(getTokenInfoKey(token), TokenInfo.class);
    }

    /**
     * 设置当前http请求的tokenInfo
     *
     * @param info    token信息
     * @param timeout token有效时间（秒），为null则取默认值
     */
    public static void setTokenInfo(TokenInfo info, Integer timeout) {
        localTokenInfo.set(info);
        saveTokenInfo(info.getTokenValue(), info, timeout);
    }

    /**
     * 设置当前线程的登录者身份（不写 token 缓存、不加载用户信息与租户）
     * <p>用于密钥等无 token 通道（MCP）建立请求级登录身份，调用方必须在 finally 中 {@link #clear()}</p>
     *
     * @param userId    登录者ID
     * @param loginType 登录类型
     */
    public static void setLoginId(Long userId, LoginType loginType) {
        var tokenInfo = new TokenInfo();
        tokenInfo.setUserId(userId);
        tokenInfo.setLoginType(loginType);
        localTokenInfo.set(tokenInfo);
    }

    /**
     * 以指定用户身份执行一段逻辑
     * <p>仅切换本线程的登录者ID，不写 token 缓存、不加载用户信息与租户；
     * 用于无登录上下文的内部通道（配置同步接收端）落库时把审计字段归属到真实执行人。</p>
     *
     * @param userId 执行者ID
     * @param action 待执行逻辑
     * @param <T>    返回类型
     * @return 逻辑执行结果
     */
    public static <T> T runAs(Long userId, Supplier<T> action) {
        var previous = localTokenInfo.get();
        var tokenInfo = new TokenInfo();
        tokenInfo.setUserId(userId);
        tokenInfo.setLoginType(LoginType.PC);
        localTokenInfo.set(tokenInfo);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                localTokenInfo.remove();
            } else {
                localTokenInfo.set(previous);
            }
        }
    }

    /**
     * 获取当前请求的compId，为null时不报错
     * <p>单公司模式下解析出默认公司后回写线程上下文，同一请求内后续调用不再重复读取配置与公司缓存；
     * 跨请求隔离由请求入口的 {@link #clear()} 保证。</p>
     */
    public static Long getCompId() {
        var compId = companyId.get();
        if (compId != null) {
            return compId;
        }
        //解析默认公司期间被缓存回填锁再次调用时按无租户上下文处理，避免无限递归
        if (Boolean.TRUE.equals(resolvingDefaultCompany.get())) {
            return null;
        }
        //如果配置了单公司/租户模式则取默认的
        if (configService != null) {
            resolvingDefaultCompany.set(Boolean.TRUE);
            try {
                var isSingle = configService.getBoolean(ConfigKey.SINGLE_COMPANY);
                if (isSingle != null && isSingle) {
                    var comp = companyService.getDefaultCompany();
                    if (comp == null) {
                        return null;
                    }
                    companyId.set(comp.getId());
                    return comp.getId();
                }
            } finally {
                resolvingDefaultCompany.remove();
            }
        }
        return null;
    }

    /**
     * 获取当前请求的compId，为null时报错
     */
    public static Long getCompIdNotNull() {
        var id = getCompId();
        if (id == null) {
            throw new NoCompIdException();
        }
        return id;
    }

    /**
     * 设置当前请求的compId
     */
    public static void setCompId(Long id) {
        AssertUtils.notNull(companyService, "未找到Bean[ICompanyService.class]");
        var comp = companyService.getById(id);
        if (comp != null && !comp.getEnable()) {
            throw new ArgumentException("公司/租户[" + comp.getName() + "]已停用");
        }
        companyId.set(id);
    }

    /**
     * 从当前登录的用户信息中获取compId并设置
     */
    public static void setCompIdFromCurrentUser() {
        var userInfo = getUserInfo();
        if (userInfo != null && userInfo.getCompId() != null) {
            setCompId(userInfo.getCompId());
        }
    }

    /**
     * 建立分享访问上下文（匿名访问可分享动态页面时由路由拦截器调用）
     *
     * @param pageId 分享动态页面ID
     */
    public static void setShareContext(Long pageId) {
        sharePageId.set(pageId);
    }

    /**
     * 判断当前请求是否处于分享访问上下文（匿名访问分享页）
     *
     * @return 是否分享上下文
     */
    public static boolean isShareContext() {
        return sharePageId.get() != null;
    }

    /**
     * 获取当前分享访问上下文的动态页面ID
     *
     * @return 分享动态页面ID，非分享上下文时为null
     */
    public static Long getSharePageId() {
        return sharePageId.get();
    }

    /**
     * 获取当前登录用户的userId
     *
     * @return 登录者ID
     */
    public static Long getLoginId() {
        var tokenInfo = getTokenInfo();
        return tokenInfo == null ? null : tokenInfo.getUserId();
    }

    /**
     * 获取当前登录者的ID，若为空则抛出异常
     *
     * @return 登录者ID
     */
    public static Long getLoginIdNotNull() {
        var tokenInfo = getTokenInfo();
        if (tokenInfo != null && tokenInfo.getUserId() != null) {
            return tokenInfo.getUserId();
        }
        throw new NotLoginException();
    }

    /**
     * 保存当前登录的用户信息（同时默认保存到缓存）
     *
     * @param userInfo 用户信息
     */
    public static void setUserInfo(UserInfo userInfo) {
        setUserInfo(userInfo, true);
    }

    /**
     * 保存当前登录的用户信息
     *
     * @param userInfo    用户信息
     * @param saveToCache 是否保存到缓存
     */
    public static void setUserInfo(UserInfo userInfo, boolean saveToCache) {
        AssertUtils.notNull(userInfo, "用户信息不能为空");
        AssertUtils.notNull(userInfo.getUserId(), "用户ID不能为空");
        AssertUtils.notNull(cacheService, "未找到Bean[ICacheService.class]");
        localUserInfo.set(userInfo);
        setCompIdFromCurrentUser();
        if (saveToCache) {
            //遍历tokens，剔除已失效的
            var tokens = userInfo.getTokens();
            if (ListUtils.isNotEmpty(tokens)) {
                for (int i = tokens.size() - 1; i >= 0; i--) {
                    if (!cacheService.exists(getTokenInfoKey(tokens.get(i)))) {
                        tokens.remove(i);
                    }
                }
            }
            saveUserInfoToCache(userInfo);
        }
    }

    /**
     * 获取当前登录的用户信息
     *
     * @return 用户信息
     */
    public static UserInfo getUserInfo() {
        var userInfo = localUserInfo.get();
        if (userInfo == null) {
            var userId = getLoginId();
            return userId == null ? null : getUserInfo(userId);
        }
        return userInfo;
    }

    /**
     * 获取当前登录的用户信息，若未登录会抛出NotLoginException
     *
     * @return 用户信息
     */
    @NonNull
    public static UserInfo getUserInfoNotNull() {
        var userInfo = localUserInfo.get();
        if (userInfo == null) {
            userInfo = getUserInfo(null);
        }
        if (userInfo == null) {
            throw new NotLoginException();
        }
        return userInfo;
    }

    /**
     * 获取指定userId的登录用户信息
     *
     * @return 用户信息
     */
    public static UserInfo getUserInfo(Long userId) {
        AssertUtils.notNull(cacheService, "未找到Bean[ICacheService.class]");
        return cacheService.get(getUserInfoKey(userId == null ? getLoginIdNotNull() : userId), UserInfo.class);
    }

    /**
     * 校验会话是否仍然可用：token存在且未超过绝对生命周期（过期则注销token）
     * <p>供不续期的校验路径（心跳）复用与普通请求一致的结论</p>
     *
     * @param token     token
     * @param tokenInfo 已从缓存读取的token信息
     * @param throwsEx  是否抛出未登录异常
     * @return 会话可用返回true
     */
    public static boolean checkSessionAlive(String token, TokenInfo tokenInfo, boolean throwsEx) {
        if (tokenInfo == null) {
            if (!throwsEx) {
                return false;
            }
            throw new NotLoginException();
        }
        //绝对生命周期：超过该时长一律强制重新登录（API token按库中overdueTime控制）
        if (!LoginType.API.equals(tokenInfo.getLoginType()) && tokenInfo.getLoginTime() != null
                && Duration.between(tokenInfo.getLoginTime(), LocalDateTime.now()).getSeconds() >= tokenAbsoluteTimeout) {
            logout(token);
            if (!throwsEx) {
                return false;
            }
            throw new NotLoginException();
        }
        return true;
    }

    /**
     * 将已校验的token信息放入本线程上下文，不写缓存、不续期（供心跳等只读校验路径复用）
     *
     * @param info token信息
     */
    public static void holdTokenInfo(TokenInfo info) {
        if (info != null) {
            localTokenInfo.set(info);
        }
    }

    /**
     * 计算会话编号：token的SHA-256前16位十六进制
     * <p>只用于在线列表展示与踢人定位，不可反推token，不能当作登录凭据</p>
     *
     * @param token token原文
     * @return 会话编号（token为空时返回空串）
     */
    @NonNull
    public static String getSessionId(String token) {
        if (StringUtils.isEmpty(token)) {
            return "";
        }
        try {
            var digest = MessageDigest.getInstance(SHA_256).digest(token.getBytes(StandardCharsets.UTF_8));
            var sb = new StringBuilder(16);
            for (var b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
                if (sb.length() >= 16) {
                    break;
                }
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new ArgumentException("会话编号计算失败");
        }
    }

    /**
     * 给token刷新心跳时间（只刷新最后心跳时间，不续期、不改写会话绑定的IP）
     * <p>心跳IP与登录时不一致视为会话被异地使用，直接注销并拒绝本次心跳</p>
     *
     * @param token token
     */
    public static void heartbeat(String token) {
        if (StringUtils.isEmpty(token)) {
            return;
        }
        var tokenInfo = getTokenInfo(token);
        if (tokenInfo == null) {
            return;
        }
        var currentIp = ContextUtils.getIp();
        //PC端会话的IP是登录时绑定的（token-check-ip依据），心跳不得改写；不一致即注销，防止以心跳重绑IP绕过校验
        if (LoginType.PC.equals(tokenInfo.getLoginType())
                && StringUtils.isNotEmpty(tokenInfo.getIp()) && StringUtils.isNotEmpty(currentIp)
                && !StringUtils.isSame(tokenInfo.getIp(), currentIp)) {
            log.warn("==> 心跳IP与会话绑定IP不一致，注销该会话：userId={}, bindIp={}, currentIp={}",
                    tokenInfo.getUserId(), tokenInfo.getIp(), currentIp);
            logout(token);
            throw new NotLoginException();
        }
        tokenInfo.setLastHeartbeatTime(LocalDateTime.now());
        updateInfo(tokenInfo, getTokenInfoKey(tokenInfo.getTokenValue()));
    }

    /**
     * 给当前的登录用户信息续期
     *
     * @param token     token
     * @param tokenInfo 已解析的token信息，由调用方从缓存读取后传入，避免同一请求内重复反序列化
     * @param throwsEx  是否抛出异常
     */
    public static void renewToken(String token, TokenInfo tokenInfo, boolean throwsEx) {
        AssertUtils.notNull(cacheService, "未找到Bean[ICacheService.class]");
        // 为空或已超绝对生命周期时按未登录处理（内部会注销token）
        if (!checkSessionAlive(token, tokenInfo, throwsEx)) {
            return;
        }
        setCompId(tokenInfo.getCompId());
        boolean todo = LoginType.RESTRICTED.equals(tokenInfo.getLoginType());
        boolean api = LoginType.API.equals(tokenInfo.getLoginType());
        //普通会话：续期判定使用独立的 lastRenewTime，lastOpTime 每请求在线程内更新、最多每 60 秒落盘一次
        boolean needRenew = true;
        boolean needPersist = true;
        if (!api && !todo) {
            int ttl = getTokenTimeout();
            var lastRenewTime = tokenInfo.getLastRenewTime();
            needRenew = lastRenewTime == null
                    || Duration.between(lastRenewTime, LocalDateTime.now()).getSeconds() >= (long) (ttl * RENEW_RATIO);
            if (needRenew) {
                tokenInfo.setLastRenewTime(LocalDateTime.now());
            }
            var lastOpTime = tokenInfo.getLastOpTime();
            needPersist = needRenew || lastOpTime == null
                    || Duration.between(lastOpTime, LocalDateTime.now()).getSeconds() >= OP_TIME_PERSIST_INTERVAL;
        }
        if (needRenew && (tokenInfo.getLoginType() == null || !api)) {
            // 延长token信息有效期至默认值（受限待办滑动续期取独立有效期）
            cacheService.delay(getTokenInfoKey(token), todo ? getTodoSessionTimeout() : tokenTimeout);
        }
        tokenInfo.setLastOpTime(LocalDateTime.now());
        // 将tokenInfo保存到本线程变量中
        int timeout = todo ? getTodoSessionTimeout() : getTokenTimeout();
        if (api) {
            var dbTokenInfo = tokenService.getToken(token);
            if (dbTokenInfo != null) {
                if (dbTokenInfo.getOverdueTime() != null) {
                    //计算离过期还剩的秒数
                    long longDiff = Duration.between(LocalDateTime.now(), dbTokenInfo.getOverdueTime()).getSeconds();
                    if (longDiff <= 0) {
                        //token已过期，不允许续期（避免timeout计算为负数），直接注销
                        logout(token);
                        if (!throwsEx) {
                            return;
                        }
                        throw new NotLoginException();
                    }
                    //如果秒数大于Integer.MAX_VALUE则设置为Integer.MAX_VALUE
                    timeout = longDiff > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) longDiff;
                } else {
                    timeout = -1;
                }
            }
        }
        if (needRenew) {
            setTokenInfo(tokenInfo, timeout);
        } else if (needPersist) {
            //已到落盘间隔但未到续期阈值：只刷新 lastOpTime，update 保留剩余 TTL，不延长会话
            updateInfo(tokenInfo, getTokenInfoKey(token));
            //必须同步放入本线程上下文：调用方续期后会从 ThreadLocal 取 tokenInfo，遗漏会误判未登录
            localTokenInfo.set(tokenInfo);
        } else {
            //未到落盘间隔：仅更新本线程上下文，不写缓存
            localTokenInfo.set(tokenInfo);
        }
        var userInfo = getUserInfo(tokenInfo.getUserId());
        // 没查询到用户信息则认为token无效，根据throwsEx判断是否要抛出未登录的异常
        if (userInfo == null) {
            logout(token);
            if (!throwsEx) {
                return;
            }
            throw new NotLoginException();
        }
        // 将用户信息保存到本线程变量中
        setUserInfo(userInfo, false);
    }

    /**
     * 保存用户信息到缓存
     *
     * @param info 要保存的用户信息
     */
    public static void saveUserInfoToCache(UserInfo info) {
        AssertUtils.notNull(info, "用户信息不能为空");
        AssertUtils.notNull(info.getUserId(), "用户ID不能为空");
        AssertUtils.notNull(cacheService, "未找到Bean[ICacheService.class]");
        cacheService.store(getUserInfoKey(info.getUserId()), info);
    }

    /**
     * 在用户会话锁内原子改写会话缓存：锁内读取最新 UserInfo → 交由 mutator 修改 → 返回非空则写回，返回 null 则删除
     * <p>多节点并发合并 tokens、刷新权限快照时禁止在锁外"读旧对象→改→整对象写回"，否则会互相覆盖丢会话；
     * 锁键为含 userId 的全局键（sys_ 前缀），集群模式由分布式锁实现串行化、单机为本地锁</p>
     *
     * @param userId  用户ID
     * @param mutator 基于最新会话信息改写并返回写回对象；返回 null 表示删除缓存（如会话已全部注销）
     */
    public static void mutateUserInfo(Long userId, UnaryOperator<UserInfo> mutator) {
        AssertUtils.notNull(userId, "用户ID不能为空");
        AssertUtils.notNull(mutator, "会话改写逻辑不能为空");
        AssertUtils.notNull(cacheService, "未找到Bean[ICacheService.class]");
        var action = new Runnable() {
            @Override
            public void run() {
                var latest = cacheService.get(getUserInfoKey(userId), UserInfo.class);
                var updated = mutator.apply(latest);
                if (updated == null) {
                    removeInfo(getUserInfoKey(userId));
                } else {
                    AssertUtils.notNull(updated.getUserId(), "用户ID不能为空");
                    cacheService.store(getUserInfoKey(userId), updated);
                }
            }
        };
        var locks = lockService;
        if (locks == null) {
            //无容器/锁服务未就绪（如单测）时退化为直接执行
            action.run();
            return;
        }
        locks.tryLock(LockKey.USER_SESSION_LOCK + userId, "用户会话", () -> {
            action.run();
            return null;
        });
    }

    /**
     * 保存token信息到缓存
     *
     * @param token token字符串
     * @param info  要保存的token信息
     */
    private static void saveTokenInfo(String token, TokenInfo info, Integer timeout) {
        storeTokenInfo(info, timeout == null ? getTokenTimeout() : timeout);
    }

    /**
     * 保存会话信息到缓存并登记在线索引（长期token与登录会话共用；timeout为null或小于0表示永久有效）
     *
     * @param info    会话信息
     * @param timeout 缓存有效期（秒）
     */
    public static void storeTokenInfo(TokenInfo info, Integer timeout) {
        AssertUtils.notNull(info, "token信息不能为空");
        AssertUtils.notEmpty(info.getTokenValue(), "token不能为空");
        AssertUtils.notNull(cacheService, "未找到Bean[ICacheService.class]");
        //记录绝对过期时刻供在线列表展示剩余有效期（无SCAN读取后不再能拿到缓存TTL）
        info.setExpireTime(timeout != null && timeout > 0 ? System.currentTimeMillis() + timeout * 1000L : null);
        if (timeout == null || timeout < 0) {
            cacheService.store(getTokenInfoKey(info.getTokenValue()), info);
        } else {
            cacheService.store(getTokenInfoKey(info.getTokenValue()), info, timeout);
        }
        indexOnline(info);
    }

    /**
     * 租户在线会话索引键
     *
     * @param compId 租户ID
     * @return 集合键
     */
    public static String getOnlineUserKey(Long compId) {
        return Constants.ONLINE_USER_SET_PRE_SYMBOLS + compId;
    }

    /**
     * 把会话登记到租户在线索引（集合保留期覆盖会话寿命，永久会话的集合不设过期；成员失效由读取时修剪）
     *
     * @param info 会话信息
     */
    public static void indexOnline(TokenInfo info) {
        if (cacheService == null || info == null || info.getCompId() == null
                || StringUtils.isEmpty(info.getTokenValue())) {
            return;
        }
        try {
            int seconds;
            var expireTime = info.getExpireTime();
            if (expireTime == null) {
                //永久会话：集合不设过期，避免长于绝对生命周期的API token被提前剔除
                seconds = 0;
            } else {
                long remain = (expireTime - System.currentTimeMillis()) / 1000 + 60;
                seconds = remain > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) Math.max(remain, tokenAbsoluteTimeout);
            }
            cacheService.setAdd(getOnlineUserKey(info.getCompId()), List.of(info.getTokenValue()), seconds);
        } catch (Throwable e) {
            //索引失败不影响登录本身，在线列表退化为缺失该会话，随下次登录/续期自动补齐
            log.warn("==> 在线会话索引登记失败,compId={},error={}", info.getCompId(), e.getMessage());
        }
    }

    /**
     * 从租户在线索引移除会话
     *
     * @param info 会话信息
     */
    public static void unindexOnline(TokenInfo info) {
        if (cacheService == null || info == null || info.getCompId() == null
                || StringUtils.isEmpty(info.getTokenValue())) {
            return;
        }
        try {
            cacheService.setRemove(getOnlineUserKey(info.getCompId()), List.of(info.getTokenValue()));
        } catch (Throwable e) {
            log.warn("==> 在线会话索引移除失败,compId={},error={}", info.getCompId(), e.getMessage());
        }
    }

    /**
     * 删除会话缓存并同步移除在线索引（会话不存在时直接删除键）
     *
     * @param token 会话token
     */
    public static void evictTokenInfo(String token) {
        if (StringUtils.isEmpty(token) || cacheService == null) {
            return;
        }
        TokenInfo info = null;
        try {
            info = cacheService.get(getTokenInfoKey(token), TokenInfo.class);
        } catch (Throwable e) {
            log.warn("==> 读取待注销会话失败,token摘要={},error={}", getSessionId(token), e.getMessage());
        }
        unindexOnline(info);
        removeInfo(getTokenInfoKey(token));
    }

    /**
     * 指定租户的在线会话清单：按索引批量取会话并修剪已失效成员，不做全库SCAN
     *
     * @param compId 租户ID
     * @return 会话信息清单（已排除缓存缺失、租户不符的成员）
     */
    public static List<TokenInfo> getOnlineTokens(Long compId) {
        if (compId == null || cacheService == null) {
            return List.of();
        }
        String setKey = getOnlineUserKey(compId);
        List<String> members;
        try {
            members = cacheService.setMembers(setKey);
        } catch (Throwable e) {
            log.warn("==> 读取在线会话索引失败,compId={},error={}", compId, e.getMessage());
            return List.of();
        }
        if (ListUtils.isEmpty(members)) {
            return List.of();
        }
        var keys = members.stream().map(AuthSupport::getTokenInfoKey).toList();
        List<String> values;
        try {
            values = cacheService.getStrings(keys);
        } catch (Throwable e) {
            log.warn("==> 批量读取在线会话失败,compId={},error={}", compId, e.getMessage());
            return List.of();
        }
        var result = new ArrayList<TokenInfo>(members.size());
        var stale = new ArrayList<String>();
        for (int i = 0; i < members.size(); i++) {
            String json = values != null && i < values.size() ? values.get(i) : null;
            TokenInfo info = StringUtils.isEmpty(json) ? null : JsonUtils.deserialize(json, TokenInfo.class);
            if (info == null || StringUtils.isEmpty(info.getTokenValue()) || !compId.equals(info.getCompId())) {
                stale.add(members.get(i));
                continue;
            }
            result.add(info);
        }
        if (!stale.isEmpty()) {
            try {
                cacheService.setRemove(setKey, stale);
            } catch (Throwable e) {
                log.warn("==> 修剪在线会话索引失败,compId={},error={}", compId, e.getMessage());
            }
        }
        return result;
    }

    /**
     * 根据key来更新信息到缓存中（如果键值不存在则忽略）
     *
     * @param info 要保存的信息
     * @param key  key
     */
    private static void updateInfo(Object info, String key) {
        AssertUtils.notNull(cacheService, "未找到Bean[ICacheService.class]");
        cacheService.update(key, info);
    }

    /**
     * 删除指定key
     */
    private static void removeInfo(String key) {
        if (StringUtils.isEmpty(key)) {
            return;
        }
        AssertUtils.notNull(cacheService, "未找到Bean[ICacheService.class]");
        cacheService.remove(key);
    }

    /**
     * 清除当前线程的登录信息
     */
    public static void clear() {
        localTokenInfo.remove();
        localUserInfo.remove();
        companyId.remove();
        sharePageId.remove();
    }

    /**
     * 恢复随消息传递的请求上下文（只写线程变量，不查库、不校验租户启用状态）
     * <p>供集群事件总线消费线程等跨线程入口使用，调用方必须在 finally 中 {@link #clear()}</p>
     */
    public static void restoreContext(Long compId, TokenInfo tokenInfo, UserInfo userInfo) {
        if (compId != null) {
            companyId.set(compId);
        }
        if (tokenInfo != null) {
            localTokenInfo.set(tokenInfo);
        }
        if (userInfo != null) {
            localUserInfo.set(userInfo);
        }
    }

    /**
     * 根据userId获取缓存中用户信息的key
     */
    public static String getUserInfoKey(Long userId) {
        if (userId == null) {
            throw new ArgumentException("userId is null");
        }
        return Constants.LOGIN_USER_INFO + userId;
    }

    /**
     * 根据token获取查看缓存中token信息的key
     */
    public static String getTokenInfoKey(String token) {
        if (token == null) {
            throw new ArgumentException("token is null");
        }
        return Constants.TOKEN_INFO_KEY + token;
    }

    /**
     * 判断当前用户是否有权限
     *
     * @param perms 权限字符（多个的话以英文逗号分隔）
     * @return 判断结果
     */
    public static boolean hasPerm(String perms) {
        AssertUtils.notEmpty(perms, "权限字符不能为空");
        return hasPerms(Arrays.stream(perms.split(",")).toList()).isEmpty();
    }

    /**
     * 批量判断当前用户是否有权限
     *
     * @param perms 需要判断的权限字符列表
     * @return 不具备的权限（非全部，判断到有不具备的权限就返回了），为空字符串表示有权限
     */
    @NonNull
    public static String hasPerms(Iterable<String> perms) {
        AssertUtils.notEmpty(perms, "权限字符列表不能为空");
        var permList = checkPermSnapshot(AuthSupport.getUserInfoNotNull()).getAuthBtnList();
        String msg = "";
        if (!permList.contains("*")) {
            for (var perm : perms) {
                if (StringUtils.isNotEmpty(perm) && !permList.contains(perm)) {
                    msg = perm;
                    break;
                }
            }
        }
        return msg;
    }

    /**
     * 判断当前用户是否有相关角色权限
     *
     * @param roles 角色编码（多个的话以英文逗号分隔）
     * @return 判断结果
     */
    public static boolean hasRole(String roles) {
        AssertUtils.notEmpty(roles, "角色编码不能为空");
        return hasRoles(Arrays.stream(roles.split(",")).toList()).isEmpty();
    }

    /**
     * 批量判断当前用户是否具有所给的角色
     *
     * @param roles 角色编码列表
     * @return 不具备的角色（非全部，判断到有不具备的权限就返回了），为空字符串表示具备
     */
    public static String hasRoles(Iterable<String> roles) {
        var userInfo = checkPermSnapshot(AuthSupport.getUserInfoNotNull());
        var roleList = userInfo.getRoles();
        String msg = "";
        if (!roleList.contains("*")) {
            for (var role : roles) {
                if (StringUtils.isNotEmpty(role) && !roleList.contains(role)) {
                    msg = role;
                    break;
                }
            }
        }
        return msg;
    }

    /**
     * 批量判断当前用户是否具有所给的角色
     *
     * @param roleIds 角色ID列表
     * @return 不具备的角色（非全部，判断到有不具备的权限就返回了），为空字符串表示具备
     */
    public static String hasRoleIds(Collection<Long> roleIds) {
        var userInfo = checkPermSnapshot(AuthSupport.getUserInfoNotNull());
        var roleList = userInfo.getRoles();
        var roles = roleService.getListByIds(roleIds).stream().map(SimpleSysRoleDTO::getCode).toList();
        String msg = "";
        if (!roleList.contains("*")) {
            for (var role : roles) {
                if (StringUtils.isNotEmpty(role) && !roleList.contains(role)) {
                    msg = role;
                    break;
                }
            }
        }
        return msg;
    }

    /**
     * 检查用户信息中的权限快照（roles、authBtnList）是否已过期，过期则懒重算并回写缓存，
     * 确保权限数据变更后无需重新登录即可在权限判断中立即生效。
     * 版本号在重算前读取：即使重算期间又发生了新的权限变更，也只会导致下次多刷新一次，不会读到旧快照
     *
     * @param userInfo 当前登录的用户信息
     * @return 刷新后的用户信息（刷新失败时返回原快照，仅记录日志不阻断权限判断）
     */
    private static UserInfo checkPermSnapshot(UserInfo userInfo) {
        if (userInfo == null || userInfo.isSuperAdmin() || userInfo.isCompAdmin()) {
            return userInfo;//管理员账号的权限恒为"*"，无需懒刷新
        }
        var latestVersion = PermCacheSupport.getPermVersion();
        if (latestVersion == null || Objects.equals(latestVersion, userInfo.getPermVersion())) {
            return userInfo;//从未发生过权限变更，或快照的版本号与全局一致，无需刷新
        }
        try {
            var roles = permService.getRoleCodes(userInfo.getUserId());
            var btnList = permService.getBtnList(userInfo.getUserId());
            userInfo.setRoles(roles);
            userInfo.setAuthBtnList(btnList);
            userInfo.setPermVersion(latestVersion);
            //锁内仅更新最新会话的权限快照字段，保留并发登录/注销写入的 tokens；会话已被注销时不再复活缓存
            mutateUserInfo(userInfo.getUserId(), latest -> {
                if (latest == null) {
                    return null;
                }
                latest.setRoles(roles);
                latest.setAuthBtnList(btnList);
                latest.setPermVersion(latestVersion);
                return latest;
            });
        } catch (Exception e) {
            log.error("==> 懒刷新用户[{}]的权限快照出错", userInfo.getUserId(), e);
        }
        return userInfo;
    }

    /**
     * 检查token的登录类型，如果是指定登录类型的，则抛出异常
     *
     * @param types 只读的登录类型
     */
    public static void checkReadOnlyLoginType(LoginType... types) {
        var tokenInfo = getTokenInfo();
        if (tokenInfo != null && types != null) {
            for (var type : types) {
                if (type != null && type.equals(tokenInfo.getLoginType())) {
                    throw new NotAllowedException("登录类型[" + type.getName() + "]只允许读取数据，不能增删改");
                }
            }
        }
    }

    /**
     * 检查token的登录类型，如果登录类型在notAllowedLoginTypeList中则抛出异常
     */
    public static void checkReadOnlyLoginType() {
        AuthSupport.checkReadOnlyLoginType(readOnlyLoginTypeSet.toArray(new LoginType[0]));
    }

    /**
     * 生成受限待办票据：userId.taskId.HmacSHA256签名（无状态长效，不知密钥无法伪造或改绑他人，绑定单一用户与任务）
     *
     * @param userId 办理人用户ID
     * @param taskId 待办任务ID
     * @return 待办票据
     */
    public static String createTodoTicket(long userId, long taskId) {
        return userId + "." + taskId + "." + hmacSha256Hex(getTodoSecret(), userId + ":" + taskId);
    }

    /**
     * 校验并解析受限待办票据（格式非法或签名不符直接报错）
     *
     * @param ticket 待办票据
     * @return 长度为2的数组：[0]=userId，[1]=taskId
     */
    public static long[] parseTodoTicket(String ticket) {
        AssertUtils.notEmpty(ticket, "待办票据不能为空");
        var parts = ticket.split("\\.");
        AssertUtils.isTrue(parts.length == 3, "待办票据无效");
        long userId;
        long taskId;
        try {
            userId = Long.parseLong(parts[0]);
            taskId = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            throw new ArgumentException("待办票据无效");
        }
        AssertUtils.isTrue(hmacSha256Hex(getTodoSecret(), userId + ":" + taskId).equals(parts[2]), "待办票据无效");
        return new long[]{userId, taskId};
    }

    /**
     * 校验当前会话是否有权操作指定任务：非受限待办类型直接放行，RESTRICTED类型绑定任务不符则拒绝
     *
     * @param taskId 待办任务ID
     */
    public static void checkTodoTaskBound(Long taskId) {
        var tokenInfo = getTokenInfo();
        if (tokenInfo == null || !LoginType.RESTRICTED.equals(tokenInfo.getLoginType())) {
            return;
        }
        if (taskId == null || !taskId.equals(tokenInfo.getBoundTaskId())) {
            throw new NotAllowedException("无权访问该待办任务");
        }
    }

    /**
     * 获取受限待办会话绑定的任务ID（实例级越权校验用）
     *
     * @return 绑定任务ID；非受限待办会话（普通登录）返回 null
     */
    public static Long getRestrictedBoundTaskId() {
        var tokenInfo = getTokenInfo();
        if (tokenInfo == null || !LoginType.RESTRICTED.equals(tokenInfo.getLoginType())) {
            return null;
        }
        return tokenInfo.getBoundTaskId();
    }

    /**
     * 获取受限待办票据密钥（未配置则禁用待办链接功能）
     *
     * @return HMAC签名密钥
     */
    @NonNull
    private static String getTodoSecret() {
        var secret = configService == null ? null : configService.getString(ConfigKey.TODO_TICKET_SECRET);
        AssertUtils.notEmpty(secret, "未配置[" + ConfigKey.TODO_TICKET_SECRET + "]，待办链接功能不可用");
        return secret;
    }

    /**
     * 计算HmacSHA256并转16进制小写
     *
     * @param secret 密钥
     * @param data   签名内容
     * @return 签名16进制串
     */
    private static String hmacSha256Hex(String secret, String data) {
        try {
            var mac = Mac.getInstance(Constants.HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), Constants.HMAC_SHA256));
            var bytes = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            var sb = new StringBuilder(bytes.length * 2);
            for (var b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new ArgumentException("待办票据签名计算失败");
        }
    }
}
