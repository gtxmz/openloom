package com.openloom.core.service.impl.auth;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.constant.HttpStatus;
import com.openloom.common.exception.*;
import com.openloom.common.utils.*;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.constant.ValidMsg;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.auth.AdSSOResult;
import com.openloom.core.domain.auth.AdssoTotpToken;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.SysFlowTaskEntity;
import com.openloom.core.domain.log.SysLoginLogEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.security.*;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.domain.user.*;
import com.openloom.core.event.ConfigEvent;
import com.openloom.core.event.LoginEvent;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import javax.naming.AuthenticationException;
import javax.naming.CommunicationException;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;

import static javax.naming.Context.*;
import com.openloom.core.service.auth.IAuthService;
import com.openloom.core.service.auth.ITotpService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.company.ICompanyService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.impl.security.LoginRiskService;
import com.openloom.core.service.impl.security.LoginSecurityMonitor;
import com.openloom.core.service.impl.security.RateLimitService;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.security.ICaptchaService;
import com.openloom.core.service.user.IAdminService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.http.HttpSupport;
import com.openloom.core.service.impl.event.LocalEventEntitySupport;
import com.openloom.core.service.impl.perm.PermCacheSupport;

@Component
@XSlf4j
@Valid
public class AuthService implements IAuthService {
    @Inject
    protected EasyEntityQuery db;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IConfigService configService;
    @Inject
    protected IUserService userService;
    @Inject
    protected ICompanyService companyService;
    @Inject
    protected IAdminService adminService;
    @Inject
    protected IPermService permService;
    @Inject
    protected ILogService logService;
    @Inject
    protected IEventBusService eventBusService;
    @Inject
    protected RateLimitService rateLimitService;
    @Inject
    protected LoginRiskService loginRiskService;
    @Inject
    protected ICaptchaService captchaService;
    @Inject
    protected LoginSecurityMonitor loginSecurityMonitor;
    @Inject
    protected IAuthService self;
    @Inject
    protected ITotpService totpService;
    @Inject("${" + ConfigKey.TOKEN_NAME + "}")
    private String tokenName;
    private String FINE_REPORT_SSO_PUBLIC_KEY;
    /**
     * 在线会话编号格式：token的SHA-256前16位十六进制（在线列表下发、踢人接口入参）
     */
    private static final Pattern SESSION_ID_PATTERN = Pattern.compile("^[0-9a-f]{16}$");
    /**
     * 在线用户列表结果短缓存时长（秒）：容忍列表最多滞后该时长，换取全量SCAN最多每5秒一次
     */
    private static final int ONLINE_USER_LIST_CACHE_SECONDS = 5;
    /**
     * 在线用户列表缓存键的最大长度：过滤值过长（name/ip）时不落缓存，避免缓存键膨胀
     */
    private static final int ONLINE_LIST_CACHE_KEY_MAX_LENGTH = 256;
    /**
     * 在线列表缓存键内过滤条件的分隔符（普通文本不会出现的控制字符）
     */
    private static final char SEP = '\u0001';
    /**
     * adSSO 补验动态码的最大失败次数：达到即销毁待验证凭证
     */
    private static final int ADSSO_TOTP_MAX_FAILURES = 5;
    /**
     * adSSO 补验动态码失败次数的缓存时长（秒），与凭证有效期同量级
     */
    private static final int ADSSO_TOTP_FAILURE_EXPIRE_SECONDS = 5 * 60;

    @Init
    public void init() {
        eventBusService.subscribe(ConfigEvent.class, message -> {
            var e = message.data();
            if (ConfigKey.FINE_REPORT_SSO_PUBLIC_KEY.equals(e.key())) {
                FINE_REPORT_SSO_PUBLIC_KEY = e.value();
            }
        });
        LocalEventEntitySupport.subscribe(LoginEvent.class, e -> {
            if (e.type().equals(LoginEventType.BEFORE_LOGIN)) {
                // 登录前事件不做记录
                return;
            }
            try {
                var loginLog = new SysLoginLogEntity();
                loginLog.setId(IdUtils.getId());
                var user = userService.getByAccount(e.account());
                if (user != null) {
                    loginLog.setUserId(user.getId());
                } else {
                    var superAdmin = db.queryable(SysAdminEntity.class).
                            where(admin -> admin.account().eq(e.account())).
                            firstOrNull();
                    AssertUtils.notNull(superAdmin, ValidMsg.USER_NOT_EXIST + ":" + e.account());
                    loginLog.setUserId(superAdmin.getId());
                }
                loginLog.setIp(ContextUtils.getIp());
                loginLog.setBrowser(ContextUtils.getBrowser());
                // 记录设备指纹（截断至32位，与访问日志口径一致），用于安全审计与撞库溯源
                var ctx = Context.current();
                var browserId = ctx == null ? null : ctx.header(Constants.BROWSER_ID_HEADER);
                if (browserId != null && browserId.length() > 32) {
                    browserId = browserId.substring(0, 32);
                }
                loginLog.setBrowserId(browserId);
                loginLog.setLoginMethod(e.method());
                loginLog.setLoginEvent(e.type());
                loginLog.setTime(LocalDateTime.now());
                logService.addLoginLogAsync(loginLog);
            } catch (Throwable ex) {
                log.error("==> 提交登录日志失败", ex);
            }
        });
    }

    @Override
    public String login(@NotBlank(message = "用户名不能为空") String account,
                        @NotBlank(message = "密码不能为空") String password,
                        Long compId,
                        @NotNull(message = "登录类型不能为空") LoginType type,
                        String captchaToken,
                        String totpCode) {
        //未指定租户（登录页未携带 compId）时按默认租户登录
        if (compId == null) {
            var defaultComp = companyService.getDefaultCompany();
            AssertUtils.notNull(defaultComp, "未找到可用的公司/租户，请联系管理员");
            compId = defaultComp.getId();
        }
        AuthSupport.setCompId(compId);
        var failedEvent = new LoginEvent(compId, LoginMethod.PWD, LoginEventType.LOGIN_FAILED, account);
        try {
            // 发布登录前事件
            var event = new LoginEvent(compId, LoginMethod.PWD, LoginEventType.BEFORE_LOGIN, account);
            LocalEventEntitySupport.publish(event);
        } catch (Throwable e) {
            log.warn("账号[{}]登录前事件触发异常:{}", account, e.getMessage());
            // 登录前事件抛出了异常，则触发登录失败事件，该事件可能也会抛异常，不管了，直接向上抛
            LocalEventEntitySupport.publish(failedEvent);
            // 登录失败事件没有抛出异常，则将登录前事件的异常抛出
            throw new BusinessException(e.getMessage(), e);
        }
        if (StringUtils.isEmpty(account) || StringUtils.isEmpty(password)) {
            // 触发登录失败事件
            LocalEventEntitySupport.publish(failedEvent);
            throw new ArgumentException(ValidMsg.USER_PWD_EMPTY);
        }
        // 账号维度限流（拦截器层拿到的是RSA密文无法解析账号，故在解密后于此检查）
        rateLimitService.checkAccount(RateLimitScene.LOGIN, account);
        // 检查账号是否处于账号级累计锁定中（与IP无关，换IP不可绕过）
        // 软锁定：锁定期内仍校验凭证，凭证正确则放行并解锁（见成功分支），仅拒绝错误的尝试；
        // 若在此直接拒绝，攻击者持续每 <锁定时长> 发一次错误登录即可把合法用户永久挡在门外
        boolean accountLocked = isAccountLocked(account);
        // 检查账号+IP是否在黑名单中
        if (isIpInBlackList(account)) {
            LocalEventEntitySupport.publish(failedEvent);
            throw new NotAllowedException(ValidMsg.IP_DISABLED);
        }
        // 验证码闸门：验证码总开关开启且风控判定需要验证码时，必须携带有效的一次性凭证
        // 凭证无效则抛601（NEED_CAPTURE），前端据此弹出滑块，校验通过后携token重登
        if (captchaService.isEnabled() && loginRiskService.captchaRequired(account)
                && !captchaService.consumeToken(captchaToken)) {
            throw new BusinessException(HttpStatus.NEED_CAPTURE, ValidMsg.NEED_CAPTCHA);
        }
        // 查用户表
        var userEntity = userService.getByAccount(account);
        if (userEntity == null) {
            // 查管理员表
            var adminEntity = adminService.getByAccount(account);
            if (adminEntity == null) {
                // 虽然未能查到这个账号，但是仍旧需要像有账号一样处理，避免被嗅探账号是否存在
                checkFailed(account);
                LocalEventEntitySupport.publish(failedEvent);
                throw new ArgumentException(ValidMsg.USER_PWD_ERR);
            } else {
                if (ContextUtils.getIp() == null || !IpUtils.isInternalIP(ContextUtils.getIp())) {//超级管理员账号只能内网登录
                    checkFailed(account);
                    LocalEventEntitySupport.publish(failedEvent);
                    throw new NotAllowedException("当前登录账号只能内网登录");
                }
                adminEntity.setCompId(compId);
                if (checkPwd(adminEntity, password)) {//账号密码验证通过
                    // 已绑定登录令牌并开启登录验证的超管还需校验动态码：未带码抛603（前端弹出动态码输入框），码错抛604
                    if (totpService.isLoginRequired(adminEntity)) {
                        if (StringUtils.isEmpty(totpCode)) {
                            throw new BusinessException(HttpStatus.NEED_TOTP, ValidMsg.NEED_TOTP);
                        }
                        if (!totpService.verify(adminEntity, totpCode)) {
                            // 动态码错误仅发布失败事件留痕，不计入口令失败锁定（口令错误照常计数）
                            checkFailed(account, true);
                            LocalEventEntitySupport.publish(failedEvent);
                            throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_ERR);
                        }
                    }
                    // 历史sha256哈希静默升级为bcrypt（失败不影响登录）
                    upgradeLegacyPwd(adminEntity, password);
                    loginSecurityMonitor.checkPwdRiskAsync(adminEntity.getId(), compId,
                            adminEntity.getAccount(), adminEntity.getName(), password, true);
                    return doPwdLogin(adminEntity, password, type);
                } else {
                    //账号密码验证失败，增加登录失败次数
                    checkFailed(account);
                    LocalEventEntitySupport.publish(failedEvent);
                    if (accountLocked) {
                        //锁定期内的错误尝试维持「账号已锁定」的对外语义，不泄露口令是否正确
                        throw new NotAllowedException(ValidMsg.ACCOUNT_DISABLED);
                    }
                    AuthSupport.setUserInfo(adminEntity.toUserInfo(), false);
                    throw new ArgumentException(ValidMsg.USER_PWD_ERR);
                }
            }
        }
        userEntity.setSuperAdmin(false);
        // 检查该用户是否停用
        if (!userEntity.getEnable()) {
            checkFailed(account);
            LocalEventEntitySupport.publish(failedEvent);
            AuthSupport.setUserInfo(userEntity.toUserInfo(), false);
            throw new ExpireException(ValidMsg.USER_DEACTIVATE);
        }
        checkExpired(userEntity);
        if (checkPwd(userEntity, password)) {//账号密码验证通过
            // 已绑定登录令牌并开启登录验证的账号还需校验动态码：未带码抛603（前端弹出动态码输入框），码错抛604
            if (totpService.isLoginRequired(userEntity)) {
                if (StringUtils.isEmpty(totpCode)) {
                    throw new BusinessException(HttpStatus.NEED_TOTP, ValidMsg.NEED_TOTP);
                }
                if (!totpService.verify(userEntity, totpCode)) {
                    // 动态码错误仅发布失败事件留痕，不计入口令失败锁定（口令错误照常计数）
                    checkFailed(account, true);
                    LocalEventEntitySupport.publish(failedEvent);
                    throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_ERR);
                }
            }
            resetRetryCount(account);
            // 历史sha256哈希静默升级为bcrypt（失败不影响登录）
            upgradeLegacyPwd(userEntity, password);
            loginSecurityMonitor.checkPwdRiskAsync(userEntity.getId(), userEntity.getCompId(),
                    userEntity.getAccount(), userEntity.getName(), password, false);
            return doPwdLogin(userEntity, password, type);
        } else {
            // 账号密码验证失败，增加登录失败次数
            checkFailed(account);
            LocalEventEntitySupport.publish(failedEvent);
            if (accountLocked) {
                //锁定期内的错误尝试维持「账号已锁定」的对外语义，不泄露口令是否正确
                throw new NotAllowedException(ValidMsg.ACCOUNT_DISABLED);
            }
            AuthSupport.setUserInfo(userEntity.toUserInfo(), false);
            throw new ArgumentException(ValidMsg.USER_PWD_ERR);
        }
    }

    /**
     * 账号密码登录统一出口：执行登录后判定是否需强制修改密码，命中时写入当前会话快照
     * <p>
     * 命中条件见 {@link #needChangePwd}；移动端豁免（不写标志、不强制）。
     * 快照写入后由拦截器对白名单外接口返回606，前端弹强制修改密码框
     *
     * @param userEntity 登录用户实体（超管或普通用户）
     * @param password   登录明文密码
     * @param type       登录类型
     * @return token
     */
    private String doPwdLogin(UserEntity userEntity, String password, LoginType type) {
        var token = doLogin(LoginMethod.PWD, userEntity, type);
        if (!LoginType.MOBILE.equals(type) && needChangePwd(userEntity, password)) {
            var tokenInfo = AuthSupport.getTokenInfo();
            if (tokenInfo != null) {
                tokenInfo.setMustChangePwd(true);
                AuthSupport.setTokenInfo(tokenInfo, null);
            }
        }
        return token;
    }

    /**
     * 判定登录账号是否需强制修改密码
     * <p>
     * 域用户恒false（密码走LDAP、不支持修改）；否则命中以下任一即true：
     * 实体带管理员设密打标（新增/重置/导入等场景），或明文密码等于系统默认密码配置值
     *
     * @param userEntity 登录用户实体
     * @param password   登录明文密码
     * @return 是否需强制修改密码
     */
    private boolean needChangePwd(UserEntity userEntity, String password) {
        if (Boolean.TRUE.equals(userEntity.getAdUser())) {
            return false;
        }
        if (Boolean.TRUE.equals(userEntity.getMustChangePwd())) {
            return true;
        }
        var defaultPwd = configService.getString(ConfigKey.DEFAULT_PWD);
        return StringUtils.isNotEmpty(defaultPwd) && defaultPwd.equals(password);
    }

    /**
     * 获取被锁定的用户列表（双轨：账号+IP级锁与账号级累计锁合并返回，用lockType区分）
     * <p>
     * 本方法从缓存中分别获取两类锁定前缀的所有键值对，提取出被锁定的用户账户信息，
     * 并从数据库中查询这些用户的具体信息，最后组合成包含用户账户、锁定类型和锁定时间的列表返回
     *
     * @param query 查询过滤条件（为null表示不过滤）
     * @return List<LockedUser> 返回被锁定的用户列表，每个用户包含账户、锁定类型和锁定时间（TTL）
     */
    @Override
    public List<LockedUser> getLockedUsers(LockedUser query) {
        // 初始化一个列表，用于存储最终的锁定用户信息
        List<LockedUser> result = new ArrayList<>();
        Set<String> accounts = new HashSet<>();
        // 从缓存中获取所有符合账号+IP黑名单前缀的键值对列表
        var list = cacheService.getList(Constants.LOGIN_IP_BLACKLIST_PRE_SYMBOLS + "*");
        // 遍历缓存列表，提取账户信息和锁定时间
        for (var cacheValue : list) {
            // getList 返回的键已还原为业务键（与 pattern 同一命名空间）
            String newKey = cacheValue.key.substring(Constants.LOGIN_IP_BLACKLIST_PRE_SYMBOLS.length());
            int index = newKey.indexOf(":");
            if (index > 0) {
                //从account:ip中提取account，从开头到英文冒号所在位置
                var account = newKey.substring(0, index);
                accounts.add(account);
                var lockedUser = new LockedUser();
                lockedUser.setAccount(account);
                lockedUser.setIp(cacheValue.value);
                lockedUser.setTtl(cacheValue.ttl.intValue());
                lockedUser.setLockType(LockType.IP_ACCOUNT);
                result.add(lockedUser);
            }
        }
        // 从缓存中获取所有符合账号级累计锁前缀的键值对列表（key即账号，ip为空）
        var accountLockList = cacheService.getList(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + "*");
        for (var cacheValue : accountLockList) {
            var account = cacheValue.key.substring(Constants.ACCOUNT_LOCK_PRE_SYMBOLS.length());
            if (StringUtils.isEmpty(account)) {
                continue;
            }
            accounts.add(account);
            var lockedUser = new LockedUser();
            lockedUser.setAccount(account);
            lockedUser.setTtl(cacheValue.ttl.intValue());
            lockedUser.setLockType(LockType.ACCOUNT);
            result.add(lockedUser);
        }
        if (!accounts.isEmpty()) {
            var userList = db.queryable(SysUserEntity.class)
                    .where(user -> user.account().in(accounts))
                    .select(user -> Select.of(String.class, user.expression().stringFormat("{0},{1}", user.account(), user.name())))
                    .toList();
            userList.addAll(db.queryable(SysAdminEntity.class)
                    .where(admin -> admin.account().in(accounts))
                    .select(admin -> Select.of(String.class, admin.expression().stringFormat("{0},{1}", admin.account(), admin.name())))
                    .toList());
            //"account,name" 按账号建索引，O(1) 关联（同一账号多行时保持先命中者优先，与原 findFirst 语义一致）
            Map<String, String> userNameMap = new HashMap<>();
            for (var item : userList) {
                int splitIndex = item.indexOf(',');
                if (splitIndex > 0) {
                    userNameMap.putIfAbsent(item.substring(0, splitIndex), item);
                }
            }
            for (var lockedUser : result) {
                lockedUser.setUserName(userNameMap.getOrDefault(lockedUser.getAccount(),
                        lockedUser.getAccount() + "(该用户不存在)"));
            }
        }
        // 返回最终的锁定用户列表
        return query == null ? result : result.stream().filter(lockedUser -> {
            boolean flag = true;
            if (StringUtils.isNotEmpty(query.getUserName())) {
                flag = lockedUser.getUserName().contains(query.getUserName());
            }
            if (flag && StringUtils.isNotEmpty(query.getIp())) {
                // 账号级锁无IP，按IP过滤时不匹配
                flag = StringUtils.isNotEmpty(lockedUser.getIp()) && lockedUser.getIp().contains(query.getIp());
            }
            if (flag && query.getLockType() != null) {
                flag = query.getLockType().equals(lockedUser.getLockType());
            }
            return flag;
        }).toList();
    }

    /**
     * 解锁用户（双轨锁定：按锁定类型分别解账号+IP级锁或账号级累计锁，同时清空失败计数）
     *
     * @param account  账号
     * @param ip       ip（锁定类型为IP_ACCOUNT时必填，ACCOUNT时忽略）
     * @param lockType 锁定类型
     */
    @Override
    public void unLockUser(@NotBlank(message = "账号不能为空") String account,
                           String ip,
                           @NotNull(message = "锁定类型不能为空") LockType lockType) {
        if (LockType.ACCOUNT.equals(lockType)) {
            // 账号级锁定键与失败计数由下方 resetRetryCount 一并清理
        } else {
            AssertUtils.isTrue(StringUtils.isNotEmpty(ip), "ip不能为空");
            cacheService.remove(Constants.LOGIN_IP_BLACKLIST_PRE_SYMBOLS + account + ":" + ip);
        }
        resetRetryCount(account);
    }

    /**
     * 获取当前在线用户列表
     *
     * @return 在线用户列表
     */
    @Override
    public List<OnLineUser> getOnLineUserList(OnLineUser query) {
        var compId = AuthSupport.getCompIdNotNull();
        //超管会话只对超管可见
        boolean superAdmin = AuthSupport.getUserInfoNotNull().isSuperAdmin();
        //结果短缓存：索引读取与用户信息聚合每5秒最多执行一次，避免管理页并发重复计算；键内已含租户与超管可见性维度，避免跨租户复用
        var cacheKey = onlineListCacheKey(compId, superAdmin, query);
        //过滤值过长时不落缓存，避免缓存键膨胀
        boolean cacheable = cacheKey.length() <= ONLINE_LIST_CACHE_KEY_MAX_LENGTH;
        if (cacheable) {
            List<OnLineUser> cached = cacheService.get(cacheKey, JsonUtils.listType(OnLineUser.class).getType());
            if (cached != null) {
                //反序列化出的副本再返回，避免调用方修改污染缓存中的结果
                return new ArrayList<>(cached);
            }
        }
        var result = new ArrayList<OnLineUser>();
        //按租户在线索引批量取会话（成员失效时读侧修剪），不再全库SCAN token键
        var tokenList = AuthSupport.getOnlineTokens(compId);
        //用户信息按userId逐键取并缓存到本轮映射，同样不做用户信息键的全量SCAN
        Map<Long, UserInfo> userMap = new HashMap<>();
        for (var tokenInfo : tokenList) {
            var user = new OnLineUser();
            //只下发会话编号（token的SHA-256前16位），token原文不得回显：持有列表即可接管在线会话
            user.setToken(AuthSupport.getSessionId(tokenInfo.getTokenValue()));
            var lastOpTime = tokenInfo.getLastOpTime();
            var lastHeartbeatTime = tokenInfo.getLastHeartbeatTime();
            user.setLastOpTime(lastOpTime);
            user.setLoginTime(tokenInfo.getLoginTime());
            boolean online = lastOpTime != null && lastOpTime.plusSeconds(70).isAfter(LocalDateTime.now());
            if (!online && lastHeartbeatTime != null && lastHeartbeatTime.plusSeconds(90).isAfter(LocalDateTime.now())) {
                online = true;
            }
            user.setOnline(online);
            user.setLoginType(tokenInfo.getLoginType());
            user.setIp(tokenInfo.getIp());
            user.setTtl(remainingTtl(tokenInfo));
            user.setBrowser(tokenInfo.getBrowser());
            var userInfo = userMap.get(tokenInfo.getUserId());
            if (userInfo == null && !userMap.containsKey(tokenInfo.getUserId())) {
                userInfo = AuthSupport.getUserInfo(tokenInfo.getUserId());
                userMap.put(tokenInfo.getUserId(), userInfo);
            }
            if (userInfo != null) {
                //非超管不得看到超管的在线会话
                if (!superAdmin && userInfo.isSuperAdmin()) {
                    continue;
                }
                user.setName(userInfo.getUserName() + "(" + userInfo.getName() + ")");
            } else {
                //归属未知的会话无法判定是否超管，对非超管一律隐藏（fail-closed）
                if (!superAdmin) {
                    continue;
                }
                user.setName("未找到该token对应的用户信息");
            }
            boolean add = true;
            if (query != null) {
                if (StringUtils.isNotEmpty(query.getName())) {
                    add = user.getName().contains(query.getName());
                }
                if (add && StringUtils.isNotEmpty(query.getIp())) {
                    add = user.getIp().contains(query.getIp());
                }
                if (add && query.getLoginType() != null) {
                    add = query.getLoginType().equals(user.getLoginType());
                }
                if (add && query.getOnline() != null) {
                    add = query.getOnline().equals(online);
                }
            }
            if (add) {
                result.add(user);
            }
        }
        if (cacheable) {
            cacheService.store(cacheKey, result, ONLINE_USER_LIST_CACHE_SECONDS);
        }
        return result;
    }

    /**
     * 在线会话剩余有效期（秒）：按会话记录的绝对过期时刻计算，null表示永久有效（返回-1）
     *
     * @param info 会话信息
     * @return 剩余秒数，-1表示永久
     */
    private static int remainingTtl(TokenInfo info) {
        var expireTime = info.getExpireTime();
        if (expireTime == null) {
            return -1;
        }
        long remain = (expireTime - System.currentTimeMillis()) / 1000;
        if (remain <= 0) {
            return 0;
        }
        return remain > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) remain;
    }

    /**
     * 构造在线用户列表的短缓存键：租户ID + 是否超管 + 规范化过滤条件（null 一律用空串，字段间用 \u0001 分隔）
     *
     * @param compId     租户ID
     * @param superAdmin 当前操作者是否超管（非超管看不到超管会话，必须进键）
     * @param query      过滤条件
     * @return 缓存键
     */
    private static String onlineListCacheKey(Long compId, boolean superAdmin, @Nullable OnLineUser query) {
        var key = new StringBuilder(Constants.ONLINE_USER_LIST_CACHE_PRE_SYMBOLS)
                .append(compId).append(':').append(superAdmin).append(':');
        if (query == null) {
            return key.toString();
        }
        key.append(query.getName() == null ? "" : query.getName()).append(SEP)
                .append(query.getIp() == null ? "" : query.getIp()).append(SEP)
                .append(query.getLoginType() == null ? "" : query.getLoginType().name()).append(SEP)
                .append(query.getOnline() == null ? "" : query.getOnline().toString());
        return key.toString();
    }

    /**
     * 踢出在线用户：入参为在线列表下发的会话编号（token的SHA-256前16位十六进制），
     * 服务端按会话编号反查该租户下的token记录并删除；非会话编号形式的入参按token原文处理（兼容旧前端）
     *
     * @param tokens 会话编号列表（兼容旧入参：token原文）
     */
    @Override
    public void kickOnLineUser(@NotNull(message = "token不能为空") List<String> tokens) {
        if (ListUtils.isEmpty(tokens)) {
            return;
        }
        var compId = AuthSupport.getCompIdNotNull();
        var operator = AuthSupport.getUserInfoNotNull();
        //会话编号 -> token信息，仅在出现会话编号形式的入参时扫描一次
        Map<String, TokenInfo> sessionMap = null;
        for (var item : tokens) {
            if (StringUtils.isEmpty(item)) {
                continue;
            }
            TokenInfo target;
            if (SESSION_ID_PATTERN.matcher(item).matches()) {
                if (sessionMap == null) {
                    sessionMap = loadSessionMap(compId);
                }
                target = sessionMap.get(item);
            } else {
                //旧入参兼容：按token原文定位，仍须属于当前租户
                var tokenInfo = cacheService.get(AuthSupport.getTokenInfoKey(item), TokenInfo.class);
                target = tokenInfo != null && compId.equals(tokenInfo.getCompId()) ? tokenInfo : null;
            }
            if (target == null || LoginType.API.equals(target.getLoginType())) {
                continue;
            }
            //非超管不得踢出超管会话；归属未知时同样拒绝（fail-closed）
            if (!operator.isSuperAdmin() && !Boolean.FALSE.equals(isSuperAdminUser(target.getUserId()))) {
                continue;
            }
            AuthSupport.logout(target.getTokenValue());
        }
    }

    /**
     * 加载当前租户下的在线会话映射（会话编号 -> token信息）
     *
     * @param compId 租户ID
     * @return 会话编号到token信息的映射
     */
    private Map<String, TokenInfo> loadSessionMap(Long compId) {
        var map = new HashMap<String, TokenInfo>();
        for (var tokenInfo : AuthSupport.getOnlineTokens(compId)) {
            map.put(AuthSupport.getSessionId(tokenInfo.getTokenValue()), tokenInfo);
        }
        return map;
    }

    /**
     * 判断指定用户是否为超管
     *
     * @param userId 用户ID
     * @return true/false；用户信息缓存缺失时返回null（归属未知）
     */
    @Nullable
    private Boolean isSuperAdminUser(Long userId) {
        var userInfo = cacheService.get(AuthSupport.getUserInfoKey(userId), UserInfo.class);
        return userInfo == null ? null : userInfo.isSuperAdmin();
    }

    /**
     * 获取帆软报表单点登录的token
     *
     * @param userName 用户名
     * @return token
     */
    @Override
    @SuppressWarnings("deprecation")
    public String getFrToken(String userName) {
        AssertUtils.notEmpty(FINE_REPORT_SSO_PUBLIC_KEY, "未配置帆软报表单点登录的公钥");
        String text = "{\"username\":\"" + userName + "\",\"issueTime\":" + System.currentTimeMillis() + "}";
        return RsaUtils.isOaepMode() ? RsaUtils.encryptByPublicKeyOaep(FINE_REPORT_SSO_PUBLIC_KEY, text) : RsaUtils.encryptByPublicKey(FINE_REPORT_SSO_PUBLIC_KEY, text);
    }

    /**
     * 登录失败后的处理（双轨锁定：账号+IP级锁与账号级累计锁独立计数、独立触发）
     *
     * @param account 登录账号
     */
    protected void checkFailed(String account) {
        checkFailed(account, false);
    }

    /**
     * 登录失败后的处理（双轨锁定：账号+IP级锁与账号级累计锁独立计数、独立触发）
     *
     * @param account     登录账号
     * @param totpFailure 失败原因是否为动态码校验失败；开启登录验证的账号仅豁免动态码错误的锁定
     */
    protected void checkFailed(String account, boolean totpFailure) {
        if (totpFailure && totpService.isLoginRequired(account)) {
            // 动态码错误不计入锁定：避免用户动态码设备丢失时账号被锁死；口令错误仍必须计数，防止 TOTP 账号被口令爆破
            return;
        }
        // 该账号当前已重试次数
        // 最大重试次数
        var maxRetryCount = configService.getInteger(ConfigKey.LOGIN_RETRY_COUNT);
        if (maxRetryCount == null) {
            maxRetryCount = 3;
        }
        if (maxRetryCount > 0) {// 最大重试次数为0的话表示不限制重试次数
            // 原子自增：并发失败请求各自拿到递增后的值，不会因“读-加-写”丢失计数绕过阈值
            int count = incrementReTryCount(account);
            // 达到最大重试次数，封账号+IP
            if (count >= maxRetryCount) {
                addIpToBlackList(account);
            }
        }
        // 账号级累计锁独立计数（login_retry计数达到IP锁阈值后不再增长，无法承载账号级累计语义）
        checkAccountLockFailed(account);
        // 记录风控失败因子（IP失败数、设备失败数、设备尝试账号集），供验证码触发判定与撞库检测使用
        loginRiskService.recordFailure(account);
    }

    /**
     * 账号级累计锁定的失败计数处理：每次登录失败累计加1，达到阈值后锁定账号（与IP无关）并发布ACCOUNT_LOCK事件
     *
     * @param account 登录账号
     */
    protected void checkAccountLockFailed(String account) {
        // 账号级锁定阈值
        var lockCount = configService.getInteger(ConfigKey.ACCOUNT_LOCK_COUNT);
        if (lockCount == null) {
            lockCount = 5;
        }
        if (lockCount <= 0) {// 阈值小于等于0表示不启用账号级累计锁
            return;
        }
        var countKey = Constants.ACCOUNT_FAIL_COUNT_PRE_SYMBOLS + account;
        // 原子自增，避免并发失败请求读到同一计数导致“账号锁阈值不触发”
        int count = cacheService.increment(countKey, 1, getAccountLockTime() * 60);
        if (count >= lockCount) {
            // 达到阈值，锁定账号并清空累计计数（锁定期满后重新累计）；
            // 并发/多节点下可能多个请求同时越过阈值，用原子 setIfAbsent 保证仅首个请求写入锁定标记并发布事件
            if (cacheService.setIfAbsent(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + account, "1", getAccountLockTime() * 60)) {
                // 发布账号级锁定事件，通知系统或其他监听者
                var lockEvent = new LoginEvent(AuthSupport.getCompIdNotNull(), null, LoginEventType.ACCOUNT_LOCK, account);
                LocalEventEntitySupport.publish(lockEvent);
            }
            cacheService.remove(countKey);
        }
    }

    /**
     * 获取账号级累计锁定的时长（分钟），未配置时默认30分钟
     *
     * @return 锁定时长（分钟）
     */
    protected int getAccountLockTime() {
        var lockTime = configService.getInteger(ConfigKey.ACCOUNT_LOCK_TIME);
        if (lockTime == null) {
            lockTime = 30;
        }
        return lockTime;
    }

    /**
     * 检查账号是否处于账号级累计锁定中（只读判断，不续期：锁定期为固定窗口，
     * 若命中即续期，攻击者每小于锁定时长发一次错误登录就能让合法用户永久无法登录）
     *
     * @param account 登录账号
     * @return 账号被锁定返回true，否则返回false
     */
    protected boolean isAccountLocked(String account) {
        var cacheKey = Constants.ACCOUNT_LOCK_PRE_SYMBOLS + account;
        return StringUtils.isNotEmpty(cacheService.getString(cacheKey));
    }

    /**
     * 根据用户信息，执行登录操作
     *
     * @param userEntity 用户实体信息表
     * @param type       登录类型
     * @return token
     */
    @Override
    public String doLogin(LoginMethod method, UserEntity userEntity, LoginType type) {
        var allowLogin = configService.getBoolean(ConfigKey.ALLOW_LOGIN);
        if (allowLogin == null) {
            allowLogin = true;
        }
        var failedEvent = new LoginEvent(AuthSupport.getCompIdNotNull(), method, LoginEventType.LOGIN_FAILED, userEntity.getAccount());
        // 账号停用校验下沉到统一登录出口：SSO/模拟登录等密码登录之外的入口同样不得为停用账号签发会话
        if (userEntity instanceof SysUserEntity sysUser && !Boolean.TRUE.equals(sysUser.getEnable())) {
            LocalEventEntitySupport.publish(failedEvent);
            AuthSupport.setUserInfo(userEntity.toUserInfo(), false);
            throw new ExpireException(ValidMsg.USER_DEACTIVATE);
        }
        // 配置了不允许登录，并且当前用户不是管理员则抛出异常
        if (!allowLogin && !userEntity.getCompAdmin()) {
            LocalEventEntitySupport.publish(failedEvent);
            AuthSupport.setUserInfo(userEntity.toUserInfo(), false);
            throw new NotAllowedException(ValidMsg.NOT_ALLOW_LOGIN);
        }
        var compId = AuthSupport.getCompIdNotNull();
        if (companyService.getById(AuthSupport.getCompIdNotNull()) == null) {
            var userInfo = new UserInfo();
            userInfo.setUserId(userEntity.getId());
            AuthSupport.setUserInfo(userInfo, false);
            throw new ArgumentException(ValidMsg.COMP_NOT_EXIST + "[" + compId + "]");
        }
        var userInfo = AuthSupport.getUserInfo(userEntity.getId());
        String singleSignOn = configService.getString(ConfigKey.SINGLE_SIGN_ON);
        if (userInfo != null && ListUtils.isNotEmpty(userInfo.getTokens())) {
            // 同类型的已登录的token
            List<TokenInfo> tokenInfoList = new ArrayList<>();
            for (int i = userInfo.getTokens().size() - 1; i >= 0; i--) {
                var token = userInfo.getTokens().get(i);
                var tokenInfo = AuthSupport.getTokenInfo(token);
                if (tokenInfo == null) {
                    userInfo.getTokens().remove(i);
                } else if (tokenInfo.getLoginType().equals(type)) {
                    tokenInfoList.add(tokenInfo);
                }
            }
            List<String> ipList = tokenInfoList.stream().map(TokenInfo::getIp).toList();
            if ("strategy1".equals(singleSignOn)) {// 后登录踢出先登录
                var userInfoTokens = userInfo.getTokens();
                // 遍历将已登录的同类型token注销
                tokenInfoList.forEach(tokenInfo -> {
                    log.info("因单一登录的策略[strategy1]注销用户id[{}]的token[{}]", tokenInfo.getUserId(), tokenInfo.getTokenValue());
                    AuthSupport.logout(tokenInfo.getTokenValue());
                    if (userInfoTokens != null) {
                        userInfoTokens.remove(tokenInfo.getTokenValue());
                    }
                });
            } else if ("strategy2".equals(singleSignOn) && !tokenInfoList.isEmpty()) {// 已登录禁止再登录
                throw new NotAllowedException("用户[" + userEntity.getAccount() + ","
                        + userEntity.getName() + "]已在IP[" + String.join(",", ipList) + "]的主机登录，请注销登录后再尝试");
            }
        }
        // 以用户表ID为key进行登录
        AuthSupport.login(userEntity.getId(), type);
        if (AuthSupport.getCompId() == null) {
            AuthSupport.setCompId(userEntity.getCompId());
        }
        var token = AuthSupport.getTokenInfo().getTokenValue();
        // 组装全新用户信息快照（角色/按钮权限），锁内合并最新会话的 token 清单，避免多节点并发登录/注销互相覆盖
        var freshUserInfo = getUserInfo(userEntity);
        AuthSupport.mutateUserInfo(userEntity.getId(), latest -> {
            if (latest != null && ListUtils.isNotEmpty(latest.getTokens())) {
                latest.getTokens().forEach(t -> {
                    if (!freshUserInfo.getTokens().contains(t)) {
                        freshUserInfo.getTokens().add(t);
                    }
                });
            }
            if (!freshUserInfo.getTokens().contains(token)) {
                freshUserInfo.getTokens().add(token);
            }
            //剔除已失效的token（与写缓存前的清理口径一致）
            freshUserInfo.getTokens().removeIf(t -> !cacheService.exists(AuthSupport.getTokenInfoKey(t)));
            return freshUserInfo;
        });
        AuthSupport.setUserInfo(freshUserInfo, false);
        var successEvent = new LoginEvent(compId, method, LoginEventType.LOGIN_SUCCESS, userEntity.getAccount());
        LocalEventEntitySupport.publish(successEvent);
        ContextUtils.setCookieStrict(Context.current(), tokenName, token, configService.getInteger(ConfigKey.TOKEN_TIMEOUT));
        return token;
    }

    /**
     * 模拟登录
     *
     * @param token token
     */
    @Override
    public void simulateLogin(String token, Long compId) {
        if (AuthSupport.getUserInfo() != null) {
            AuthSupport.logout();
        }
        AuthSupport.setCompId(compId);
        Long userId = cacheService.get(Constants.SIMULATE_LOGIN_TOKEN_KEY + token, Long.class);
        if (userId != null) {
            cacheService.remove(Constants.SIMULATE_LOGIN_TOKEN_KEY + token);
            var userEntity = userService.getById(userId);
            if (userEntity != null) {
                doLogin(LoginMethod.SIMULATE, userEntity, LoginType.SIMULATE);
                ContextUtils.getContextNotNull().cookieSet("refreshUserInfo", "true");
            }
            ContextUtils.getContextNotNull().redirect(Constants.LOGIN_URL);//跳转到登录页面.有token的话会自动跳转到首页，如果直接跳转到首页会报404
        } else {
            throw new ArgumentException("token无效！");
        }
    }

    /**
     * 获取模拟登录的url
     *
     * @param userId 用户ID
     * @return url
     */
    @Override
    public String getSimulateLoginUrl(Long userId) {
        AssertUtils.notNull(userId, "userId不能为空");
        var uuid = IdUtils.getSimpleUUID();
        cacheService.store(Constants.SIMULATE_LOGIN_TOKEN_KEY + uuid, userId, 5 * 60);
        return "/auth/simulateLogin?simulateToken=" + uuid + "&compId=" + AuthSupport.getCompId();
    }

    /**
     * 获取受限待办链接（供事件订阅方推送外部OA等平台使用，不暴露HTTP接口）
     *
     * @param userId 办理人用户ID
     * @param taskId 待办任务ID
     * @return 相对路径链接，由调用方拼接域名后推送
     */
    @Override
    public String getTodoLoginUrl(Long userId, Long taskId) {
        return getTodoLoginUrl(userId, taskId, false);
    }

    /**
     * 获取指定端的受限待办链接：PC 跳业务表单页，移动端跳移动流程表单页（Vant）
     *
     * @param userId 办理人用户ID
     * @param taskId 待办任务ID
     * @param mobile true=移动端链接，false=PC端链接
     * @return 相对路径链接，由调用方拼接域名后推送
     */
    @Override
    public String getTodoLoginUrl(Long userId, Long taskId, boolean mobile) {
        AssertUtils.notNull(userId, "userId不能为空");
        AssertUtils.notNull(taskId, "taskId不能为空");
        var task = db.queryable(SysFlowTaskEntity.class).whereById(taskId).firstOrNull();
        AssertUtils.notNull(task, "任务不存在");
        var ticket = AuthSupport.createTodoTicket(userId, taskId);
        var redirect = (mobile ? "/#/mobileFlowForm?instanceId=" : "/#/bizForm?instanceId=") + task.getInstanceId();
        return "/auth/todoLogin?todoToken=" + ticket + "&redirect=" + URLEncoder.encode(redirect, StandardCharsets.UTF_8);
    }

    /**
     * 受限待办免登：票据验签→按任务所属实例定租户→受限会话登录（RESTRICTED类型+绑定taskId）→
     * 组装用户信息快照（与doLogin同源）→写token与受限标记cookie→校验后跳转办理页。
     * 校验办理人归属：票据用户须为任务当前办理人，任务转办后旧链接不再可用；受限会话的越权操作仍由checkTodoTaskBound收口拦截
     *
     * @param ctx       web上下文
     * @param todoToken 待办票据
     * @param redirect  跳转地址（须为/#/bizForm开头的站内hash路由，非法时回落登录页）
     */
    @Override
    public void todoLogin(Context ctx, String todoToken, String redirect) {
        var ticket = AuthSupport.parseTodoTicket(todoToken);
        var userId = ticket[0];
        var taskId = ticket[1];
        var task = db.queryable(SysFlowTaskEntity.class).whereById(taskId).firstOrNull();
        AssertUtils.notNull(task, "任务不存在");
        //票据中的用户须为该待办的实际办理人，非办理人身份的链接一律拒绝
        if (task.getAssigneeId() == null || task.getAssigneeId() != userId) {
            throw new ArgumentException("待办链接与办理人不匹配");
        }
        //此刻尚未设置会话租户，需跳过CompEntity自动追加的comp_id过滤，租户由实例数据给出
        var instance = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .whereById(task.getInstanceId()).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        if (AuthSupport.getUserInfo() != null) {
            AuthSupport.logout();
        }
        AuthSupport.setCompId(instance.getCompId());
        var userEntity = userService.getById(userId);
        AssertUtils.notNull(userEntity, "用户不存在");
        AuthSupport.login(userId, LoginType.RESTRICTED, taskId);
        //组装用户信息快照（角色/按钮权限），锁内合并最新会话的 token 清单防同用户其它端会话信息丢失
        var freshUserInfo = getUserInfo(userEntity);
        var token = AuthSupport.getTokenInfo().getTokenValue();
        AuthSupport.mutateUserInfo(userId, latest -> {
            if (latest != null && ListUtils.isNotEmpty(latest.getTokens())) {
                latest.getTokens().forEach(t -> {
                    if (!freshUserInfo.getTokens().contains(t)) {
                        freshUserInfo.getTokens().add(t);
                    }
                });
            }
            if (!freshUserInfo.getTokens().contains(token)) {
                freshUserInfo.getTokens().add(token);
            }
            freshUserInfo.getTokens().removeIf(t -> !cacheService.exists(AuthSupport.getTokenInfoKey(t)));
            return freshUserInfo;
        });
        AuthSupport.setUserInfo(freshUserInfo, false);
        LocalEventEntitySupport.publish(new LoginEvent(AuthSupport.getCompIdNotNull(), LoginMethod.RESTRICTED,
                LoginEventType.LOGIN_SUCCESS, userEntity.getAccount()));
        ContextUtils.setCookieStrict(ctx, tokenName, token, AuthSupport.getTodoSessionTimeout());
        ctx.cookieSet(Constants.TODO_SESSION_COOKIE, "1", 60);
        ctx.redirect(resolveTodoRedirect(redirect));
    }

    /** 受限待办允许跳转的站内路由前缀（PC业务表单页 / 移动端流程表单页） */
    private static final List<String> TODO_REDIRECT_PREFIXES = List.of("/#/bizForm", "/#/mobileFlowForm");

    /**
     * 校验受限待办跳转地址：仅放行站内hash路由（TODO_REDIRECT_PREFIXES），防开放重定向
     *
     * @param redirect 待校验的跳转地址
     * @return 合法的站内地址，非法时回落登录页
     */
    private String resolveTodoRedirect(String redirect) {
        if (StringUtils.isEmpty(redirect) || !redirect.startsWith("/") || redirect.startsWith("//")
                || redirect.contains("://")
                || TODO_REDIRECT_PREFIXES.stream().noneMatch(redirect::startsWith)) {
            return Constants.LOGIN_URL;
        }
        return redirect;
    }

    @Override
    public UserInfo getUserInfo(@NotNull(message = "userId不能为空") Long userId) {
        var user = userService.getById(userId);
        if (user == null) {
            var admin = adminService.getById(userId);
            AssertUtils.notNull(admin, "用户ID[" + userId + "]不存在！");
            admin.setSuperAdmin(true);
            admin.setCompAdmin(true);
            return self.getUserInfo(admin);
        }
        user.setSuperAdmin(false);
        return self.getUserInfo(user);
    }

    @Override
    public UserInfo getUserInfo(@NotNull(message = "userEntity不能为空") UserEntity userEntity) {
        var compId = userEntity.getCompId();
        AssertUtils.notNull(compId, "userEntity中公司/租户ID不能为空");
        var userInfo = userEntity.toUserInfo();
        // 可能会跨租户查，需要先缓存当前的compId，调整为目标值，然后再改回来
        var currentCompId = AuthSupport.getCompId();
        AuthSupport.setCompId(compId);
        try {
            //当前线程可能没有token信息，判空避免NPE
            var tokenInfo = AuthSupport.getTokenInfo();
            if (tokenInfo != null) {
                userInfo.getTokens().add(tokenInfo.getTokenValue());
            }
            if (userEntity.getCompAdmin() || userEntity.getSuperAdmin()) {
                userInfo.setAuthBtnList(List.of("*"));
                if (userEntity.getSuperAdmin()) {
                    userInfo.setRoles(List.of("*"));
                } else {
                    userInfo.setRoles(List.of("compAdmin"));
                }
            } else {
                //查询人员对应的角色编码列表（含岗位关联的角色与全局角色）
                userInfo.setRoles(permService.getRoleCodes(userEntity.getId()));
                userInfo.setAuthBtnList(permService.getBtnList(userEntity.getId()));
                //记录快照计算时的权限版本号，与全局版本号不一致时会在权限判断中懒刷新（管理员账号不记录，始终为null）
                userInfo.setPermVersion(PermCacheSupport.getPermVersion());
            }
        } finally {
            AuthSupport.setCompId(currentCompId);
        }
        return userInfo;
    }

    @Lock(value = LockKey.TOKEN_EDIT, name = "长期token")
    public void addOrUpdateLongTermToken(@Validated @NotNull(message = ValidMsg.PARAM_CAN_NOT_BE_NULL) SysTokenDTO token) {
        var userEntity = userService.getById(token.getUserId());
        AssertUtils.notNull(userEntity, "用户ID[" + token.getUserId() + "]不存在！");
        if (userEntity.getOverdueTime() != null) {
            var newOverdueTime = token.getOverdueTime() == null ? userEntity.getOverdueTime() :
                    (token.getOverdueTime().isAfter(userEntity.getOverdueTime()) ? userEntity.getOverdueTime() : token.getOverdueTime());
            token.setOverdueTime(newOverdueTime);
        }
        if (token.getId() == null) {//新增
            token.setId(IdUtils.getId());
            token.setToken(IdUtils.getSimpleUUID());
            db.insertable(token.toEntity()).executeRows();
            if (token.getEnable()) {
                saveLongTermTokenCache(token, userEntity);
            }
        } else {//更新
            var dbEntity = db.queryable(SysTokenEntity.class).whereById(token.getId()).firstOrNull();
            AssertUtils.notNull(dbEntity, "id[" + token.getId() + "]的记录不存在！");
            token.setToken(dbEntity.getToken());//直接用数据库值去覆盖，不允许前端修改token的值
            if (!dbEntity.getEnable().equals(token.getEnable())) {//前端修改了启用状态
                if (token.getEnable()) {//修改为启用则添加缓存信息
                    saveLongTermTokenCache(token, userEntity);
                } else {//修改为禁用则删除缓存信息
                    AuthSupport.evictTokenInfo(token.getToken());
                    var tokenValue = token.getToken();
                    AuthSupport.mutateUserInfo(token.getUserId(), userInfo -> {
                        if (userInfo == null) {
                            return null;
                        }
                        var tokens = userInfo.getTokens();
                        if (tokens == null || tokens.isEmpty()) {
                            return null;
                        }
                        tokens.remove(tokenValue);
                        return tokens.isEmpty() ? null : userInfo;
                    });
                }
            }
        }
    }

    @Lock(value = LockKey.TOKEN_EDIT, name = "长期token")
    public void deleteLongTermTokens(@NotNull(message = ValidMsg.PARAM_CAN_NOT_BE_NULL) List<Long> ids) {
        AssertUtils.notEmpty(ids, "ids不能为空");
        var entityList = db.queryable(SysTokenEntity.class).whereByIds(ids).toList();
        if (ListUtils.isNotEmpty(entityList)) {
            db.deletable(SysTokenEntity.class).whereByIds(ids).executeRows();
            for (var entity : entityList) {
                AuthSupport.evictTokenInfo(entity.getToken());
                var userEntity = userService.getById(entity.getUserId());
                if (userEntity != null) {
                    var tokenValue = entity.getToken();
                    AuthSupport.mutateUserInfo(entity.getUserId(), latest -> getNewUserInfo(userEntity, null, tokenValue, latest));
                }
            }
        }
    }

    protected void saveLongTermTokenCache(SysTokenDTO token, SysUserEntity userEntity) {
        AssertUtils.notNull(token, "tokenDTO不能为空");
        AssertUtils.notNull(userEntity, "用户ID[" + token.getUserId() + "]不存在！");
        if (token.getOverdueTime() == null) {//没有设置过期时间则永久保存
            AuthSupport.storeTokenInfo(getNewTokenInfo(token), null);
            AuthSupport.mutateUserInfo(token.getUserId(), latest -> getNewUserInfo(userEntity, token.getToken(), null, latest));
        } else {
            var now = LocalDateTime.now();
            if (token.getOverdueTime().isAfter(now)) {
                long longDiff = Duration.between(now, token.getOverdueTime()).getSeconds();
                int diff = longDiff > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) longDiff;
                AuthSupport.storeTokenInfo(getNewTokenInfo(token), diff);
                AuthSupport.mutateUserInfo(token.getUserId(), latest -> getNewUserInfo(userEntity, token.getToken(), null, latest));
            } else {
                AuthSupport.evictTokenInfo(token.getToken());
                AuthSupport.mutateUserInfo(token.getUserId(), latest -> getNewUserInfo(userEntity, null, token.getToken(), latest));
            }
        }
    }

    protected TokenInfo getNewTokenInfo(SysTokenDTO token) {
        var tokenInfo = cacheService.get(AuthSupport.getTokenInfoKey(token.getToken()), TokenInfo.class);
        if (tokenInfo == null) {
            tokenInfo = new TokenInfo();
        }
        tokenInfo.setTokenValue(token.getToken());
        tokenInfo.setUserId(token.getUserId());
        tokenInfo.setLoginType(LoginType.API);
        tokenInfo.setCompId(AuthSupport.getCompIdNotNull());
        tokenInfo.setIpAllowedList(token.getAllowedIpList());
        return tokenInfo;
    }

    protected UserInfo getNewUserInfo(SysUserEntity userEntity, String addToken, String delToken, UserInfo latest) {
        var userInfo = latest;
        if (userInfo == null) {
            userInfo = userEntity.toUserInfo();
        }
        userInfo.setRoles(db.queryable(SysUserRoleEntity.class)
                .leftJoin(SysRoleEntity.class, (userRole, role) -> userRole.roleId().eq(role.id()))
                .where((userRole, role) -> {
                    userRole.userId().eq(userEntity.getId());
                    role.enable().eq(true);
                })
                .selectColumn((_, role) -> role.code()).distinct().toList());
        userInfo.setAuthBtnList(permService.getBtnList(userEntity.getId()));//与getUserInfo口径一致（含菜单BTN码+业务数据动态权限码）
        userInfo.setPermVersion(PermCacheSupport.getPermVersion());//记录快照计算时的权限版本号，供后续判断快照是否过期
        if (userInfo.getTokens() == null) {
            userInfo.setTokens(new ArrayList<>());
        }
        if (addToken != null && !userInfo.getTokens().contains(addToken)) {
            userInfo.getTokens().add(addToken);
        }
        if (delToken != null) {
            userInfo.getTokens().remove(delToken);
        }
        //遍历userInfo的token列表，如果列表中的token对应的缓存信息不存在则删除
        for (var i = userInfo.getTokens().size() - 1; i >= 0; i--) {
            var token = userInfo.getTokens().get(i);
            var key = AuthSupport.getTokenInfoKey(token);
            if (!cacheService.exists(key)) {
                cacheService.remove(key);
                userInfo.getTokens().remove(i);
            }
        }
        return userInfo;
    }

    protected void checkExpired(SysUserEntity userEntity) {
        AssertUtils.notNull(userEntity, "userEntity不能为null");
        if (userEntity.getOverdueTime() != null && userEntity.getOverdueTime().isBefore(LocalDateTime.now())) {
            checkFailed(userEntity.getAccount());
            var failedEvent = new LoginEvent(AuthSupport.getCompIdNotNull(), LoginMethod.PWD, LoginEventType.LOGIN_FAILED, userEntity.getAccount());
            LocalEventEntitySupport.publish(failedEvent);
            AuthSupport.setUserInfo(userEntity.toUserInfo(), false);
            throw new ExpireException(ValidMsg.USER_EXPIRED);
        }
    }

    protected int getLockTime() {
        // 配置中的封IP的时长（分钟）
        var lockTime = configService.getInteger(ConfigKey.IP_LOCK_TIME);
        // 如果未设置封IP时长，则默认为15分钟
        if (lockTime == null) {
            lockTime = 15;
        }
        return lockTime;
    }

    /**
     * 将当前访问者IP添加到黑名单中
     * 此方法用于在检测到非法登录尝试后，将用户的IP地址添加到黑名单中以阻止进一步的访问
     *
     * @param account 用户账户名，用于标识用户
     * @throws BusinessException 如果无法获取IP地址，则抛出异常
     */
    protected void addIpToBlackList(String account) {
        // 获取当前访问者的IP地址
        String ip = ContextUtils.getIp();
        // 如果IP地址为空，则抛出异常
        if (StringUtils.isEmpty(ip)) {
            throw new BusinessException(ValidMsg.GET_IP_ERR);
        }

        // 将IP地址存储到缓存中，键为账户名和IP地址的组合，值为IP地址，过期时间为lockTime * 60秒
        cacheService.store(Constants.LOGIN_IP_BLACKLIST_PRE_SYMBOLS + account + ":" + ip, ip, getLockTime() * 60);
        // 发布登录锁定事件，通知系统或其他监听者
        var failedEvent = new LoginEvent(AuthSupport.getCompIdNotNull(), null, LoginEventType.LOGIN_LOCK, account);
        LocalEventEntitySupport.publish(failedEvent);
    }

    /**
     * 检查请求者的IP是否在因多次账号密码错误而产生的临时黑名单中
     * 与全局黑名单不同，这个黑名单是临时的，基于特定账号和IP的登录尝试情况
     *
     * @param account 用户账号，用于标识哪个用户的登录尝试导致了IP被临时拉黑
     * @return 如果IP在临时黑名单中，则返回true；否则返回false
     * @throws BusinessException      如果无法获取请求者的IP地址，则抛出此异常
     * @throws NotWebContextException 如果当前上下文不是Web上下文，则抛出此异常
     */
    protected boolean isIpInBlackList(String account) {
        // 获取当前请求的上下文
        var ctx = Context.current();
        // 如果上下文存在
        if (ctx != null) {
            // 获取请求者的IP地址
            var ip = IpUtils.getIp(ctx);
            // 如果IP地址为空，抛出异常
            if (StringUtils.isEmpty(ip)) {
                throw new BusinessException(ValidMsg.GET_IP_ERR);
            }
            var cacheKey = Constants.LOGIN_IP_BLACKLIST_PRE_SYMBOLS + account + ":" + ip;
            // 从缓存中获取该IP地址对应的临时黑名单记录（只读判断，不续期：黑名单为固定窗口）
            return StringUtils.isNotEmpty(cacheService.getString(cacheKey));
        } else {
            // 如果上下文不存在，抛出异常
            throw new NotWebContextException(ValidMsg.GET_CONTEXT_ERR);
        }
    }

    /**
     * 原子累加登录错误重试次数（并发安全）
     *
     * @param account 登录账号
     * @return 累加后的次数
     */
    protected int incrementReTryCount(String account) {
        return cacheService.increment(Constants.LOGIN_RETRY_COUNT_PRE_SYMBOLS + account, 1, getLockTime() * 60);
    }

    /**
     * 检查密码是否正确
     *
     * @param user 用户的实体对象
     * @param pwd  密码
     * @return 验证结论
     */
    protected boolean checkPwd(UserEntity user, String pwd) {
        if (user.getAdUser()) {// 是域账号则走域账号验证逻辑
            return checkAdLogin(user.getAccount(), pwd);
        }
        // 非域账号校验本地哈希（bcrypt；存量sha256(密码+盐+用户ID)格式由PasswordUtils自动兼容）
        return PasswordUtils.matches(pwd, user.getPassword(), user.getSalt(), user.getId());
    }

    /**
     * 登录成功后：将历史sha256格式的密码哈希静默升级为bcrypt
     * 升级失败只记警告、绝不影响登录结果；域账号不涉及本地哈希，跳过
     *
     * @param user   登录用户实体（超管或普通用户）
     * @param rawPwd 密码明文（本次登录校验通过的密码）
     */
    protected void upgradeLegacyPwd(UserEntity user, String rawPwd) {
        if (user.getAdUser() || !PasswordUtils.isLegacy(user.getPassword())) {
            return;
        }
        try {
            boolean upgraded = user instanceof SysAdminEntity admin
                    ? adminService.upgradePwdToBcrypt(admin.getId(), rawPwd, admin.getPassword())
                    : userService.upgradePwdToBcrypt(user.getId(), rawPwd, user.getPassword());
            if (upgraded) {
                log.info("账号[{}]密码哈希已静默升级为bcrypt", user.getAccount());
            }
        } catch (Throwable e) {
            log.warn("账号[{}]密码哈希静默升级失败（不影响登录）", user.getAccount(), e);
        }
    }

    /**
     * 域账号密码认证
     *
     * @param account  域账号
     * @param password 密码
     * @return 认证是否通过
     */
    protected boolean checkAdLogin(String account, String password) {
        // 检查用户名和密码是否为空
        if (StringUtils.isEmpty(account) || StringUtils.isEmpty(password)) {
            return false;
        }
        // 获取公司ID
        Long compId = AuthSupport.getCompId();
        // 如果公司ID为空，则抛出异常
        if (compId == null) {
            throw new ArgumentException(ValidMsg.COMPID_EMPTY);
        }
        // 根据公司ID查询公司信息
        var comp = db.queryable(SysCompEntity.class).whereById(compId).firstOrNull();
        AssertUtils.notNull(comp, ValidMsg.COMPID_EMPTY);
        // 检查公司信息中是否配置了域服务器和端口
        if (StringUtils.isEmpty(comp.getDomainServer()) || comp.getDomainServerPort() == null) {
            throw new ArgumentException(ValidMsg.COMP_DOMAIN_NOT_CONFIG);
        }
        // 获取域名称
        String domainName = comp.getDomainName();
        if (StringUtils.isEmpty(domainName)) {
            throw new ArgumentException("域控DN未配置");
        }
        // 检查用户名是否以域名称开头，如果不是，则添加域名称前缀
        if (!account.toUpperCase().startsWith(domainName)) {
            account = domainName + "\\" + account;
        }
        // 声明上下文变量
        DirContext ctx = null;
        // 获取环境变量
        var env = getStringHashtable(account, password, comp);
        // 尝试初始化上下文，如果成功则表示账号密码正确
        try {
            ctx = new InitialDirContext(env);
            return true;
        } catch (AuthenticationException e) {
            // 认证失败异常处理
            log.error("域用户/密码验证失败！", e);
            return false;
        } catch (CommunicationException e) {
            // 连接失败异常处理
            log.error("AD域连接失败!", e);
            return false;
        } catch (Throwable e) {
            // 其他异常处理
            log.error("身份验证未知异常!", e);
            return false;
        } finally {
            // 关闭上下文连接
            if (ctx != null) {
                try {
                    ctx.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * 创建一个包含字符串键值对的Hashtable，用于存储LDAP连接和认证信息
     * 此方法根据提供的用户名、密码和系统组件信息，准备一个环境变量集合，以便在LDAP连接时使用
     *
     * @param account  用户名，用于LDAP认证
     * @param password 密码，用于LDAP认证
     * @param comp     系统组件实体，包含域控服务器地址和端口信息
     * @return Hashtable<String, String> 包含LDAP连接和认证信息的Hashtable
     */
    protected Hashtable<String, String> getStringHashtable(String account, String password, SysCompEntity comp) {
        // 初始化环境变量集合
        var env = new Hashtable<String, String>();
        // LDAP访问安全级别(none,simple,strong);
        env.put(SECURITY_AUTHENTICATION, "simple");
        // 设置AD的用户名，用于认证
        env.put(SECURITY_PRINCIPAL, account);
        // 设置AD的密码，用于认证
        env.put(SECURITY_CREDENTIALS, password);
        // 设置LDAP工厂类，指定用于创建LDAP上下文的类
        env.put(INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        // 设置连接超时时间为3秒，防止长时间等待连接建立
        env.put("com.sun.jndi.ldap.connect.timeout", "3000");
        // 设置域控服务地址及端口，构造LDAP服务的URL
        env.put(PROVIDER_URL, "ldap://" + comp.getDomainServer()
                + ":" + comp.getDomainServerPort());
        // 返回填充好的环境变量集合
        return env;
    }

    /**
     * 域环境免密自动登录（基于AD_SSO接口）
     *
     * @param compId 公司/租户ID
     * @param key    用户信息的key
     * @return token
     */
    @Override
    public String adSsoLogin(@Nullable Long compId, @NotNull(message = "key不能为空") @NonNull String key) {
        var comp = getCompEntity(compId);
        AssertUtils.notEmpty(comp.getAdssoUserInfoCode(), "公司/租户未配置ADSSO地址code");
        AuthSupport.setCompId(comp.getId());
        var result = HttpSupport.of(comp.getAdssoUserInfoCode()).addQueryParam("key", key).execute(AdSSOResult.class);
        if (result == null || result.getData() == null) {
            throw new ArgumentException("AD_SSO接口异常");
        }
        if (result.getCode() != 0) {
            throw new ArgumentException(StringUtils.isEmpty(result.getMessage()) ? "AD_SSO接口异常" : result.getMessage());
        }
        if (StringUtils.isNotEmpty(result.getData().getUserName())) {
            // TOTP 闸门已统一收口在 ssoLogin（需要补验时返回 null，凭证 cookie 已下发）
            return self.ssoLogin(comp.getId(), result.getData().getUserName(), LoginMethod.AD_SSO, LoginType.PC);
        }
        return null;
    }

    /**
     * adSSO 登录前检查是否需要补验登录令牌（TOTP）动态码：需要时生成一次性待验证凭证、下发凭证cookie
     *
     * @param compId   公司/租户ID
     * @param userName 域账号
     * @return true=已下发待验证凭证（调用方应中断本次登录）；false=无需补验，继续原登录流程
     */
    private boolean prepareAdssoTotpVerify(Long compId, String userName) {
        var user = userService.getByAccount(userName);
        if (user == null || !totpService.isLoginRequired(user)) {
            return false;
        }
        var ctx = ContextUtils.getContextNotNull();
        var uuid = IdUtils.getSimpleUUID();
        var credential = new AdssoTotpToken();
        credential.setCompId(compId);
        credential.setUserName(userName);
        //来源绑定：凭证记录签发时的客户端IP与UA摘要，校验阶段比对，防止凭证被转交其他浏览器使用
        credential.setClientIp(IpUtils.getIp(ctx));
        credential.setUaHash(HashUtils.md5(ctx.userAgent()));
        cacheService.store(Constants.ADSSO_TOTP_TOKEN_PRE_SYMBOLS + uuid, credential, 5 * 60);
        ctx.cookieSet(Constants.ADSSO_TOTP_COOKIE, uuid);
        return true;
    }

    /**
     * 校验 adSSO 免密登录补验的动态码并完成登录
     * <p>待验证凭证只从 cookie 读取，请求参数中的凭证一律忽略；凭证绑定签发时的IP与UA摘要，
     * 不一致即销毁凭证并按失效处理（不泄露具体原因）</p>
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    @Override
    public void adSsoTotpVerify(String totpCode) {
        var ctx = ContextUtils.getContextNotNull();
        var token = ctx.cookie(Constants.ADSSO_TOTP_COOKIE);
        var key = Constants.ADSSO_TOTP_TOKEN_PRE_SYMBOLS + token;
        var credential = StringUtils.isEmpty(token) ? null : cacheService.get(key, AdssoTotpToken.class);
        if (credential == null) {
            throw new BusinessException(HttpStatus.ADSSO_TOTP_TOKEN_INVALID, ValidMsg.ADSSO_TOTP_EXPIRED);
        }
        //来源绑定比对：IP或UA摘要不一致即销毁凭证，统一按"凭证已失效"返回
        if (!Objects.equals(credential.getClientIp(), IpUtils.getIp(ctx))
                || !Objects.equals(credential.getUaHash(), HashUtils.md5(ctx.userAgent()))) {
            cacheService.remove(key);
            throw new BusinessException(HttpStatus.ADSSO_TOTP_TOKEN_INVALID, ValidMsg.ADSSO_TOTP_EXPIRED);
        }
        AuthSupport.setCompId(credential.getCompId());
        var user = userService.getByAccount(credential.getUserName());
        if (user == null) {
            cacheService.remove(key);
            throw new BusinessException(HttpStatus.ADSSO_TOTP_TOKEN_INVALID, ValidMsg.ADSSO_TOTP_EXPIRED);
        }
        // 动态码错误时保留凭证允许有限次重试（与登录页603/604链路一致，不触发失败计数锁定），
        // 但按凭证维度计失败次数，达到阈值立即销毁凭证，避免换IP无限尝试
        if (totpService.isLoginRequired(user) && !totpService.verify(user, totpCode)) {
            var failKey = Constants.ADSSO_TOTP_FAILURE_PRE_SYMBOLS + token;
            if (cacheService.increment(failKey, 1, ADSSO_TOTP_FAILURE_EXPIRE_SECONDS) >= ADSSO_TOTP_MAX_FAILURES) {
                cacheService.remove(key);
                cacheService.remove(failKey);
            }
            throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_ERR);
        }
        // 通过后凭证一次性消费，并清除浏览器端凭证cookie，走正式登录全链路（token与登录态cookie由doLogin下发）
        cacheService.remove(key);
        cacheService.remove(Constants.ADSSO_TOTP_FAILURE_PRE_SYMBOLS + token);
        ctx.cookieRemove(Constants.ADSSO_TOTP_COOKIE);
        var ssoToken = doSsoLogin(credential.getCompId(), credential.getUserName(), LoginMethod.AD_SSO, LoginType.PC);
        if (ssoToken == null) {
            throw new ArgumentException("登录失败，请联系管理员");
        }
    }

    @Override
    public String ssoLogin(@NotNull(message = "公司/租户ID不能为空") Long compId,
                           @NotBlank(message = "用户名不能为空") String userName,
                           @NotNull(message = "登录方式不能为空") LoginMethod method,
                           @NotNull(message = "登录类型不能为空") LoginType loginType) {
        // 设置公司ID到登录上下文（TOTP 闸门与用户查询都依赖租户上下文）
        AuthSupport.setCompId(compId);
        // 统一 TOTP 闸门：开启登录令牌验证的账号，任何单点登录入口（ADSSO/帆软/企微）都必须先补验动态码
        if (prepareAdssoTotpVerify(compId, userName)) {
            return null;
        }
        return doSsoLogin(compId, userName, method, loginType);
    }

    /**
     * 单点登录主体（不含 TOTP 闸门）：供已通过动态码校验的链路直接进入
     *
     * @param compId    公司/租户ID
     * @param userName  用户名
     * @param method    登录方式
     * @param loginType 登录类型
     * @return token；登录前事件失败返回null
     */
    private String doSsoLogin(Long compId, String userName, LoginMethod method, LoginType loginType) {
        // 设置公司ID到登录上下文
        AuthSupport.setCompId(compId);
        // 根据用户名获取用户信息
        var user = userService.getByAccount(userName);
        // 如果用户存在，则进一步处理
        if (user != null) {
            checkExpired(user);
            // 即便登录不成功也要记录下userInfo，日志那边需要
            AuthSupport.setUserInfo(user.toUserInfo(), false);
            // 如果用户是公司管理员，则不允许通过单点登录
            if (user.getCompAdmin() && !configService.getBoolean(ConfigKey.ALLOW_ADMIN_SSO_LOGIN)) {
                throw new NotAllowedException(ValidMsg.ADMIN_SSO_NOT_ALLOWED);
            }
            // 发布登录前事件
            try {
                var event = new LoginEvent(compId, LoginMethod.AD_SSO, LoginEventType.BEFORE_LOGIN, userName);
                LocalEventEntitySupport.publish(event);
            } catch (Throwable e) {
                // 如果登录前事件处理失败，则发布登录失败事件并返回null
                var event = new LoginEvent(compId, LoginMethod.AD_SSO, LoginEventType.LOGIN_FAILED, userName);
                LocalEventEntitySupport.publish(event);
                return null;
            }
            // 如果所有验证都通过，则执行最终的登录操作
            return doLogin(method, user, loginType);
        } else {
            // 如果用户不存在，则抛出异常
            throw new ArgumentException(String.format("用户[%1$s]不存在", userName));
        }
    }

    /**
     * 重置登录失败次数（含账号级累计锁的独立计数）；软锁定下凭证校验通过即解锁，锁定键一并清除
     *
     * @param account 账号
     */
    protected void resetRetryCount(String account) {
        cacheService.remove(Constants.LOGIN_RETRY_COUNT_PRE_SYMBOLS + account);
        cacheService.remove(Constants.ACCOUNT_FAIL_COUNT_PRE_SYMBOLS + account);
        cacheService.remove(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + account);
    }

    /**
     * 解绑登录令牌（TOTP）：校验动态码通过后清除当前登录账号的令牌绑定
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    @Override
    public void unbindTotp(String totpCode) {
        var loginId = AuthSupport.getLoginIdNotNull();
        UserEntity user = userService.getById(loginId);
        boolean isAdmin = false;
        if (user == null) {
            user = adminService.getById(loginId);
            isAdmin = true;
        }
        AssertUtils.notNull(user, ValidMsg.USER_NOT_EXIST);
        AssertUtils.isTrue(StringUtils.isNotEmpty(user.getTotpSecret()), ValidMsg.TOTP_NOT_BOUND);
        // 账号维度限流（拦截器层无法解析账号，故在服务内补查），防动态码暴力尝试
        rateLimitService.checkAccount(RateLimitScene.TOTP_UNBIND, user.getAccount());
        if (!totpService.verify(user, totpCode)) {
            throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_ERR);
        }
        totpService.deactivate(loginId, isAdmin);
    }

    /**
     * 校验超管凭据（配置同步接收端专用）：账号 + 密码 + 动态码，且不创建登录会话。
     * <p>
     * 动态码为强制项，与「登录令牌校验」开关无关：账号未绑定登录令牌直接拒绝。
     * 密码与动态码校验失败的计数、账号锁定复用登录的失败处理，防止把同步接口当口令爆破通道。
     *
     * @param account  超管账号
     * @param password 密码明文
     * @param totpCode 登录令牌（TOTP）动态码
     * @return 校验通过的超级管理员实体
     */
    @Override
    public SysAdminEntity verifySuperAdminCredentials(String account, String password, String totpCode) {
        AssertUtils.isTrue(StringUtils.isNotEmpty(account) && StringUtils.isNotEmpty(password),
                ValidMsg.USER_PWD_EMPTY);
        // 账号维度限流在服务内补查（拦截器层拿到的是密文，无法解析账号）
        rateLimitService.checkAccount(RateLimitScene.CONFIG_SYNC, account);
        AssertUtils.isTrue(!isAccountLocked(account), ValidMsg.ACCOUNT_DISABLED);
        //接收端是免登录的外部请求，没有租户上下文，超管账号按全库查询
        var adminEntity = adminService.getByAccountCrossTenant(account);
        if (adminEntity == null) {
            // 与登录一致：账号不存在也走失败计数，避免被嗅探账号是否存在
            checkFailed(account);
            throw new ArgumentException(ValidMsg.USER_PWD_ERR);
        }
        // 配置同步不接受未绑定登录令牌的超管
        AssertUtils.isTrue(StringUtils.isNotEmpty(adminEntity.getTotpSecret()), "该账号未绑定登录令牌，不允许执行配置同步");
        if (!checkPwd(adminEntity, password)) {
            checkFailed(account);
            throw new ArgumentException(ValidMsg.USER_PWD_ERR);
        }
        if (StringUtils.isEmpty(totpCode) || !totpService.verify(adminEntity, totpCode)) {
            checkFailed(account, true);
            throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_ERR);
        }
        resetRetryCount(account);
        return adminEntity;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SysAdminEntity verifyCurrentAdminTotp(String totpCode) {
        var adminEntity = adminService.getById(AuthSupport.getLoginIdNotNull());
        AssertUtils.notNull(adminEntity, ValidMsg.USER_NOT_EXIST);
        // 危险操作不接受未绑定登录令牌的超管，与配置同步接收端同口径
        AssertUtils.isTrue(StringUtils.isNotEmpty(adminEntity.getTotpSecret()), "该账号未绑定登录令牌，不允许执行配置同步");
        rateLimitService.checkAccount(RateLimitScene.CONFIG_SYNC, adminEntity.getAccount());
        if (StringUtils.isEmpty(totpCode) || !totpService.verify(adminEntity, totpCode)) {
            checkFailed(adminEntity.getAccount(), true);
            throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_ERR);
        }
        resetRetryCount(adminEntity.getAccount());
        return adminEntity;
    }

    protected SysCompEntity getCompEntity(Long compId) {
        SysCompEntity comp;
        // 检查公司ID是否为null，若为null则获取默认配置了域控服务器的公司信息
        if (compId == null) {
            comp = companyService.getDefaultCompWithDomain();
            // 如果未找到配置了域控服务器的公司，则抛出异常
            if (comp == null) {
                throw new ArgumentException("单点登录失败，未查询到配置了域控服务器的公司");
            }
        } else {
            // 根据公司ID获取公司信息
            comp = companyService.getById(compId);
            // 如果公司ID不存在，则抛出异常
            if (comp == null) {
                throw new ArgumentException(String.format("公司ID[%1$s]不存在", compId));
            }
        }
        return comp;
    }
}
