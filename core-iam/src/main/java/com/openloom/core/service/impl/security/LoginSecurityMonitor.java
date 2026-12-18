package com.openloom.core.service.impl.security;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.utils.PasswordUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.domain.notice.NoticeScopeType;
import com.openloom.core.domain.notice.NoticeType;
import com.openloom.core.domain.notice.SysNoticeDTO;
import com.openloom.core.domain.security.LoginEventType;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysPwdHistoryEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.event.LoginEvent;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.notice.INoticeService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.service.impl.event.LocalEventEntitySupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Init;
import org.noear.solon.core.handle.Context;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import com.openloom.core.service.impl.user.UserService;

/**
 * 登录安全监控：弱口令/历史口令复用检测（登录成功路径）与撞库检测（登录失败路径），
 * 命中后记录结构化告警日志并发送站内紧急通知（带去重防风暴）。接收人默认=当前租户管理员
 * （sys_user.comp_admin=true）；登录人本人为超管（弱口令）或被锁账号为超管账号
 * （ACCOUNT_LOCK/LOGIN_LOCK）时改发 sys_admin 全表账号。
 * <p>
 * 弱口令字典 = 内置资源 {@code dict/weak-passwords.txt}（启动加载常驻）+ 配置
 * {@code open-loom.login.weak-pwd-custom}（逗号分隔，实时读取合并）。改密/设密环节的源头阻断
 * 由 {@code UserService.checkPwdStrength} 复用本类的 {@link #isWeakPassword(String)} 实现。
 */
@Component
@XSlf4j
public class LoginSecurityMonitor {
    /**
     * 内置弱口令字典的类路径资源
     */
    private static final String DICT_RESOURCE = "dict/weak-passwords.txt";
    /**
     * 告警去重标记的有效期（秒），默认30分钟
     */
    private static final int ALERT_DEDUP_SECONDS = 30 * 60;
    /**
     * 紧急通知的有效期（分钟）
     */
    private static final int URGENT_EXP_MINUTES = 30;
    /**
     * 告警类型：弱口令
     */
    private static final String ALERT_WEAK_PWD = "WEAK_PWD";
    /**
     * 告警类型：历史口令复用
     */
    private static final String ALERT_PWD_REUSE = "PWD_REUSE";
    /**
     * 告警类型：同IP撞库
     */
    private static final String ALERT_STUFFING_IP = "STUFFING_IP";
    /**
     * 告警类型：同设备撞库
     */
    private static final String ALERT_STUFFING_DEV = "STUFFING_DEV";
    /**
     * 告警类型：账号级累计锁定
     */
    private static final String ALERT_ACCOUNT_LOCK = "ACCOUNT_LOCK";
    /**
     * 告警类型：账号+IP级锁定
     */
    private static final String ALERT_LOGIN_LOCK = "LOGIN_LOCK";
    /**
     * 通知标题
     */
    private static final String NOTICE_TITLE = "登录安全告警";

    /**
     * 内置弱口令字典（小写归一化，后台加载完成后替换为不可变集合；加载前为空集合）
     */
    private volatile Set<String> builtInDict = Set.of();

    @Inject
    private ICacheService cacheService;
    @Inject
    private IConfigService configService;
    @Inject
    private INoticeService noticeService;
    @Inject
    private LoginRiskService loginRiskService;
    @Inject
    private EasyEntityQuery db;

    /**
     * 后台加载内置弱口令字典并订阅登录事件（撞库检测与锁定告警）
     */
    @Init
    public void init() {
        //字典加载与启动关键路径无依赖，后台执行；加载完成前弱口令检测仅依赖自定义配置
        ThreadUtils.run(this::loadBuiltInDict);
        LocalEventEntitySupport.subscribe(LoginEvent.class, this::onLoginEvent);
    }

    /**
     * 从类路径加载内置弱口令字典（按行读取，去空白、转小写、跳过空行与#注释）
     */
    private void loadBuiltInDict() {
        var dict = new HashSet<String>();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(DICT_RESOURCE)) {
            if (in == null) {
                log.warn("==> 未找到内置弱口令字典资源[{}]，弱口令检测仅依赖自定义配置", DICT_RESOURCE);
                return;
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    var pwd = line.trim();
                    if (StringUtils.isEmpty(pwd) || pwd.startsWith("#")) {
                        continue;
                    }
                    dict.add(pwd.toLowerCase());
                }
            }
            builtInDict = Set.copyOf(dict);
            log.info("==> 内置弱口令字典加载完成，共[{}]条", builtInDict.size());
        } catch (Throwable e) {
            log.error("==> 加载内置弱口令字典失败", e);
        }
    }

    /**
     * 弱口令检测总开关，未配置时默认开启
     *
     * @return 是否启用弱口令检测
     */
    public boolean isWeakPwdCheckEnabled() {
        var enabled = configService.getBoolean(ConfigKey.WEAK_PWD_CHECK);
        return enabled == null || enabled;
    }

    /**
     * 判定密码是否为弱口令（内置字典 + 自定义配置合并，原文与小写归一化双重比对）
     *
     * @param pwd 密码明文
     * @return 命中弱口令返回true
     */
    public boolean isWeakPassword(String pwd) {
        if (!isWeakPwdCheckEnabled() || StringUtils.isEmpty(pwd)) {
            return false;
        }
        var lower = pwd.toLowerCase();
        if (builtInDict.contains(lower)) {
            return true;
        }
        for (var custom : customDict()) {
            if (StringUtils.isNotEmpty(custom)
                    && (custom.equals(pwd) || custom.toLowerCase().equals(lower))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 读取自定义弱口令配置（逗号分隔，实时读取以支持热更新）
     *
     * @return 自定义弱口令集合
     */
    private Set<String> customDict() {
        var set = new LinkedHashSet<String>();
        var custom = configService.getString(ConfigKey.WEAK_PWD_CUSTOM);
        if (StringUtils.isNotEmpty(custom)) {
            for (var item : custom.split(Constants.SPE1)) {
                var trimmed = item.trim();
                if (StringUtils.isNotEmpty(trimmed)) {
                    set.add(trimmed);
                }
            }
        }
        return set;
    }

    /**
     * 登录成功后异步检测弱口令与历史口令复用，命中则告警（不阻断登录）
     *
     * @param userId     登录成功的用户ID（普通用户=sys_user主键，超管=sys_admin主键）
     * @param compId     租户ID
     * @param account    账号
     * @param name       姓名
     * @param plainPwd   密码明文
     * @param superAdmin 登录人本人是否为超管（由调用方按登录分支传入，true=sys_admin分支）
     */
    public void checkPwdRiskAsync(Long userId, Long compId, String account, String name, String plainPwd, boolean superAdmin) {
        if (userId == null || StringUtils.isEmpty(plainPwd) || !isWeakPwdCheckEnabled()) {
            return;
        }
        var context = Context.current();
        ThreadUtils.run(() -> {
            try {
                AuthSupport.setCompId(compId);
                ContextUtils.setContext(context);
                checkPwdRisk(userId, account, name, plainPwd, superAdmin);
            } catch (Throwable e) {
                log.error("==> 登录密码风险检测异常", e);
            } finally {
                AuthSupport.clear();
                ContextUtils.clearContext();
            }
        });
    }

    /**
     * 执行弱口令与历史口令复用检测
     *
     * @param userId     用户ID
     * @param account    账号
     * @param name       姓名
     * @param plainPwd   密码明文
     * @param superAdmin 登录人本人是否为超管（true=弱口令告警改发所有超管）
     */
    private void checkPwdRisk(Long userId, String account, String name, String plainPwd, boolean superAdmin) {
        var userDesc = account + "(" + name + ")";
        if (isWeakPassword(plainPwd)) {
            var content = "用户[" + userDesc + "]当前登录密码命中弱口令字典，存在被爆破风险，建议尽快通知其修改密码。";
            alert(ALERT_WEAK_PWD, String.valueOf(userId), content, superAdmin);
        }
        if (isPwdReused(userId, plainPwd)) {
            var content = "用户[" + userDesc + "]当前登录密码与其历史密码重复（口令复用），建议通知其设置全新密码。";
            alert(ALERT_PWD_REUSE, String.valueOf(userId), content, false);
        }
    }

    /**
     * 判定当前密码是否与历史密码重复（逐行比对，兼容bcrypt与存量sha256摘要，与改密防重复同法）
     *
     * @param userId   用户ID
     * @param plainPwd 密码明文
     * @return 命中历史口令返回true
     */
    private boolean isPwdReused(Long userId, String plainPwd) {
        if (userId == null) {
            return false;
        }
        var historyList = db.queryable(SysPwdHistoryEntity.class)
                .where(ph -> ph.userId().eq(userId))
                .toList();
        return historyList.stream()
                .anyMatch(h -> StringUtils.isNotEmpty(h.getPassword())
                        && PasswordUtils.matches(plainPwd, h.getPassword(), h.getSalt(), h.getUserId()));
    }

    /**
     * 登录事件处理：撞库检测（LOGIN_FAILED）与锁定告警（LOGIN_LOCK/ACCOUNT_LOCK）
     *
     * @param e 登录事件
     */
    private void onLoginEvent(LoginEvent e) {
        try {
            switch (e.type()) {
                case LOGIN_FAILED -> detectStuffing(e);
                case ACCOUNT_LOCK -> onAccountLock(e);
                case LOGIN_LOCK -> onLoginLock(e);
                default -> {
                }
            }
        } catch (Throwable ex) {
            log.error("==> 登录安全监控处理事件[{}]异常", e.type(), ex);
        }
    }

    /**
     * 撞库检测：同IP窗口失败数或同设备尝试账号数达到阈值时告警
     *
     * @param e 登录失败事件
     */
    private void detectStuffing(LoginEvent e) {
        if (!loginRiskService.isEnabled()) {
            return;
        }
        var ip = ContextUtils.getIp();
        var ipThreshold = getInt(ConfigKey.RISK_STUFFING_IP_THRESHOLD, 20);
        if (StringUtils.isNotEmpty(ip) && ipThreshold > 0) {
            var ipFail = loginRiskService.getIpFailCount(ip);
            if (ipFail >= ipThreshold) {
                var content = "检测到疑似撞库攻击：IP[" + ip + "]在风控窗口内累计登录失败[" + ipFail
                        + "]次（阈值" + ipThreshold + "），最近尝试账号[" + e.account() + "]。";
                alert(ALERT_STUFFING_IP, ip, content, false);
            }
        }
        var browserId = currentBrowserId();
        var devThreshold = getInt(ConfigKey.RISK_STUFFING_DEV_THRESHOLD, 5);
        if (StringUtils.isNotEmpty(browserId) && devThreshold > 0) {
            var devAccounts = loginRiskService.getDevAccountCount(browserId);
            if (devAccounts >= devThreshold) {
                var content = "检测到疑似撞库攻击：设备指纹[" + browserId + "]在风控窗口内尝试了[" + devAccounts
                        + "]个不同账号（阈值" + devThreshold + "）。";
                alert(ALERT_STUFFING_DEV, browserId, content, false);
            }
        }
    }

    /**
     * 账号级累计锁定告警（受 open-loom.login.account-lock-alert 开关控制）
     *
     * @param e 账号锁定事件
     */
    private void onAccountLock(LoginEvent e) {
        if (!isLockAlertEnabled()) {
            return;
        }
        var toSuperAdmins = isSuperAdminAccount(e.account());
        var content = "账号[" + e.account() + "]因登录失败累计次数超限被锁定（账号级累计锁，与IP无关），锁定期间换IP不可绕过。";
        alert(ALERT_ACCOUNT_LOCK, e.account(), content, toSuperAdmins);
    }

    /**
     * 账号+IP级锁定告警（受 open-loom.login.account-lock-alert 开关控制）
     *
     * @param e 登录锁定事件
     */
    private void onLoginLock(LoginEvent e) {
        if (!isLockAlertEnabled()) {
            return;
        }
        var toSuperAdmins = isSuperAdminAccount(e.account());
        var ip = ContextUtils.getIp();
        var content = "账号[" + e.account() + "]因密码错误次数超限，其账号及IP[" + ip + "]已被临时锁定。";
        alert(ALERT_LOGIN_LOCK, e.account() + Constants.SPE2 + ip, content, toSuperAdmins);
    }

    /**
     * 账号锁定紧急通知开关，未配置时默认开启
     *
     * @return 是否启用锁定告警
     */
    private boolean isLockAlertEnabled() {
        var enabled = configService.getBoolean(ConfigKey.ACCOUNT_LOCK_ALERT);
        return enabled == null || enabled;
    }

    /**
     * 发送登录安全告警：先做去重（同类型同维度30分钟内仅通知一次），再记录日志并向路由确定的接收人发送紧急通知
     *
     * @param type          告警类型（去重维度之一）
     * @param dimValue      告警维度值（去重维度之一）
     * @param content       告警内容
     * @param toSuperAdmins 接收人路由：true=发给sys_admin全表账号，false=发给当前租户管理员
     */
    private void alert(String type, String dimValue, String content, boolean toSuperAdmins) {
        log.warn("==> [登录安全告警][{}] {}", type, content);
        if (StringUtils.isEmpty(dimValue)) {
            return;
        }
        var dedupKey = Constants.SEC_ALERT_PRE_SYMBOLS + type + Constants.SPE2 + dimValue;
        //原子占位去重：多节点同时触发告警时仅首个节点发送通知，不会重复通知
        if (!cacheService.setIfAbsent(dedupKey, "1", ALERT_DEDUP_SECONDS)) {
            // 命中去重窗口，仅记日志不重复通知
            return;
        }
        var recipientIds = toSuperAdmins ? findAllSuperAdmins() : findTenantAdmins();
        if (recipientIds.isEmpty()) {
            log.warn("==> [登录安全告警][{}] 未找到告警接收人，跳过站内通知", type);
            return;
        }
        try {
            var dto = new SysNoticeDTO();
            dto.setType(NoticeType.MESSAGE);
            dto.setTitle(NOTICE_TITLE);
            dto.setContent(content);
            dto.setScopeType(NoticeScopeType.USER);
            dto.setUserIds(recipientIds);
            dto.setUrgent(true);
            dto.setUrgentExp(LocalDateTime.now().plusMinutes(URGENT_EXP_MINUTES));
            noticeService.sendNotice(dto);
        } catch (Throwable e) {
            log.error("==> [登录安全告警][{}] 发送站内通知失败", type, e);
        }
    }

    /**
     * 查询当前租户的管理员用户ID列表（comp_admin=true，租户过滤由上下文自动附加）
     *
     * @return 管理员用户ID列表
     */
    private List<Long> findTenantAdmins() {
        try {
            return db.queryable(SysUserEntity.class)
                    .where(user -> user.compAdmin().eq(true))
                    .select(user -> user.id())
                    .toList();
        } catch (Throwable e) {
            log.error("==> 查询租户管理员失败", e);
            return new ArrayList<>();
        }
    }

    /**
     * 查询全部超级管理员用户ID列表（sys_admin 全表，无租户维度，异步线程直接可用）
     *
     * @return 超级管理员用户ID列表
     */
    private List<Long> findAllSuperAdmins() {
        try {
            return db.queryable(SysAdminEntity.class)
                    .select(admin -> admin.id())
                    .toList();
        } catch (Throwable e) {
            log.error("==> 查询全部超级管理员失败", e);
            return new ArrayList<>();
        }
    }

    /**
     * 判定账号是否为超管账号：命中sys_admin且当前租户无同名sys_user才算超管（与登录身份解析同口径，sys_user优先）
     *
     * @param account 账号
     * @return 是超管账号返回true
     */
    private boolean isSuperAdminAccount(String account) {
        if (StringUtils.isEmpty(account)) {
            return false;
        }
        try {
            return db.queryable(SysAdminEntity.class)
                    .where(admin -> admin.account().eq(account))
                    .any()
                    && !db.queryable(SysUserEntity.class)
                    .where(user -> user.account().eq(account))
                    .any();
        } catch (Throwable e) {
            log.error("==> 判定超管账号失败", e);
            return false;
        }
    }

    private int getInt(String key, int def) {
        var v = configService.getInteger(key);
        return v == null ? def : v;
    }

    private String currentBrowserId() {
        var ctx = Context.current();
        return ctx == null ? null : ctx.header(Constants.BROWSER_ID_HEADER);
    }
}
