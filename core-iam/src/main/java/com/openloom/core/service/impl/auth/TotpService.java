package com.openloom.core.service.impl.auth;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.constant.HttpStatus;
import com.openloom.common.constant.LockKey;
import com.openloom.common.constant.ValidMsg;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.security.TotpBindVO;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.UserEntity;
import com.openloom.core.service.user.IAdminService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.auth.ITotpService;
import com.openloom.core.service.impl.security.RateLimitService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.TotpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;

/**
 * 登录令牌（TOTP）服务实现
 * <p>
 * 普通用户（sys_user）与超级管理员（sys_admin）统一处理：按雪花ID路由账号所在表（ID全局唯一无歧义）；
 * 动态码校验独立于登录流程，非登录场景（如查询机密数据等敏感操作）可注入复用
 */
@Component
@XSlf4j
public class TotpService implements ITotpService {
    /**
     * 动态码步长（秒），与 TotpUtils 内的 TOTP 标准实现保持一致
     */
    private static final long TOTP_STEP_SECONDS = 30;
    /**
     * 校验允许的时钟偏差步数（前后各1个步长），与 TotpUtils.verify 保持一致
     */
    private static final int TOTP_WINDOW_STEPS = 1;
    /**
     * 已消费动态码的登记时长（秒）：覆盖前后各1个步长的有效窗口，窗口内同一步长再次出现即为重放
     */
    private static final int TOTP_USED_TTL_SECONDS = 90;

    @Inject
    protected EasyEntityQuery db;
    @Inject
    protected IUserService userService;
    @Inject
    protected IAdminService adminService;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IConfigService configService;
    @Inject
    protected RateLimitService rateLimitService;

    /**
     * 初始化登录令牌（TOTP）绑定：为当前登录账号生成密钥与二维码链接
     *
     * @return 绑定信息（含otpauth链接与Base32密钥）
     */
    @Override
    public TotpBindVO bindInit() {
        AuthSupport.checkReadOnlyLoginType();
        var user = getCurrentUser();
        AssertUtils.isTrue(StringUtils.isEmpty(user.getTotpSecret()), ValidMsg.TOTP_ALREADY_BOUND);
        var secret = TotpUtils.generateSecret();
        var issuer = configService.getString(ConfigKey.TITLE);
        if (StringUtils.isEmpty(issuer)) {
            issuer = "Openloom";
        }
        var vo = new TotpBindVO();
        vo.setSecret(secret);
        vo.setUri(TotpUtils.buildOtpAuthUri(issuer, user.getAccount(), secret));
        cacheService.store(Constants.TOTP_BIND_PRE_SYMBOLS + user.getId(), secret, getTotpBindExpire());
        return vo;
    }

    /**
     * 确认登录令牌（TOTP）绑定：校验动态码通过后写入密钥并默认开启登录验证，
     * 同时清除该账号遗留的登录失败计数与锁定
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    @Override
    @Lock(value = LockKey.USER_EDIT, name = "登录令牌")
    @Transaction
    @CacheRemove(tags = CacheKey.USER_TAG + "," + CacheKey.SYSADMIN_TAG)
    public void bindConfirm(String totpCode) {
        AuthSupport.checkReadOnlyLoginType();
        var user = getCurrentUser();
        AssertUtils.isTrue(StringUtils.isEmpty(user.getTotpSecret()), ValidMsg.TOTP_ALREADY_BOUND);
        var cacheKey = Constants.TOTP_BIND_PRE_SYMBOLS + user.getId();
        var secret = cacheService.getString(cacheKey);
        // 暂存密钥不存在说明二维码已过期（或未先调用bindInit），引导前端重新生成
        if (StringUtils.isEmpty(secret)) {
            throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_QR_EXPIRED);
        }
        if (!verifyOnce(user.getId(), secret, totpCode)) {
            throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_ERR);
        }
        saveTotp(user.getId(), isAdminUser(user), secret, true);
        cacheService.remove(cacheKey);
        // 清除绑定前遗留的失败计数与锁定，保证"绑定后不再触发锁定"的告知与现状一致
        clearLoginLocks(user.getAccount());
    }

    /**
     * 设置当前登录账号的登录验证开关（开启前必须已绑定令牌）
     *
     * @param enabled 登录时是否校验动态码
     */
    @Override
    @Lock(value = LockKey.USER_EDIT, name = "登录令牌")
    @Transaction
    @CacheRemove(tags = CacheKey.USER_TAG + "," + CacheKey.SYSADMIN_TAG)
    public void setLoginEnabled(boolean enabled) {
        AuthSupport.checkReadOnlyLoginType();
        var user = getCurrentUser();
        // 未绑定令牌不允许开启登录验证（未绑定或解绑后开关自动为关闭状态）
        if (enabled) {
            AssertUtils.isTrue(StringUtils.isNotEmpty(user.getTotpSecret()), ValidMsg.TOTP_NOT_BOUND);
        }
        saveLoginEnabled(user.getId(), isAdminUser(user), enabled);
    }

    /**
     * 解绑账号的登录令牌（清除密钥并关闭登录验证开关）
     *
     * @param userId  账号ID（普通用户或超管，雪花ID全局唯一）
     * @param isAdmin 是否为超级管理员账号（true对应sys_admin表，false对应sys_user表）
     */
    @Override
    @Lock(value = LockKey.USER_EDIT, name = "登录令牌")
    @Transaction
    @CacheRemove(tags = CacheKey.USER_TAG + "," + CacheKey.SYSADMIN_TAG)
    public void deactivate(Long userId, boolean isAdmin) {
        AuthSupport.checkReadOnlyLoginType();
        saveTotp(userId, isAdmin, null, false);
    }

    /**
     * 校验指定账号的动态码（供非登录场景复用；只要已绑定令牌即可校验，与登录验证开关无关）
     *
     * @param user     账号实体（普通用户或超管）
     * @param totpCode 待校验的动态码
     * @return 已绑定令牌且动态码有效返回true，未绑定或动态码错误返回false
     */
    @Override
    public boolean verify(UserEntity user, String totpCode) {
        if (user == null || StringUtils.isEmpty(user.getTotpSecret())) {
            return false;
        }
        return verifyOnce(user.getId(), user.getTotpSecret(), totpCode);
    }

    /**
     * 校验当前登录账号的动态码（通用验证接口；未绑定令牌或动态码错误时抛出异常）
     * <p>除动态码本身外叠加账号维度限流与失败累计锁定：该接口在已登录会话下可被用于持续枚举6位码，
     * 拦截器层只能按IP/设备限流，账号维度必须在此补查</p>
     *
     * @param totpCode 待校验的动态码
     */
    @Override
    public void verifyCurrent(String totpCode) {
        var user = getCurrentUser();
        if (StringUtils.isEmpty(user.getTotpSecret())) {
            throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_NOT_BOUND);
        }
        rateLimitService.checkAccount(RateLimitScene.TOTP_VERIFY, user.getAccount());
        AssertUtils.isFalse(isAccountLocked(user.getAccount()), ValidMsg.TOTP_LOCKED);
        if (!verifyOnce(user.getId(), user.getTotpSecret(), totpCode)) {
            addFailCount(user.getAccount());
            throw new BusinessException(HttpStatus.TOTP_FAIL, ValidMsg.TOTP_ERR);
        }
        resetFailCount(user.getAccount());
    }

    /**
     * 校验动态码并实现一次性消费：命中某个时间步长后按(账号,步长)登记，窗口内同一步长再次出现直接拒绝
     *
     * @param userId   账号ID
     * @param secret   Base32编码的共享密钥
     * @param totpCode 待校验的动态码
     * @return 校验通过且该步长首次出现返回true
     */
    private boolean verifyOnce(Long userId, String secret, String totpCode) {
        var timestep = matchTimestep(secret, totpCode);
        if (timestep == null) {
            return false;
        }
        //原子自增充当一次性消费：同一(账号,步长)只有首次校验通过，其余视为重放
        var usedKey = Constants.TOTP_USED_PRE_SYMBOLS + userId + ":" + timestep;
        return cacheService.increment(usedKey, 1, TOTP_USED_TTL_SECONDS) <= 1;
    }

    /**
     * 计算动态码命中的时间步长序号（与 TotpUtils.verify 的偏差窗口一致，逐步长恒定时间比较）
     *
     * @param secret   Base32编码的共享密钥
     * @param totpCode 待校验的动态码
     * @return 命中的时间步长序号，未命中返回null
     */
    @Nullable
    private Long matchTimestep(String secret, String totpCode) {
        if (StringUtils.isEmpty(secret) || StringUtils.isEmpty(totpCode)) {
            return null;
        }
        byte[] codeBytes = totpCode.getBytes(StandardCharsets.UTF_8);
        long baseStep = Instant.now().getEpochSecond() / TOTP_STEP_SECONDS;
        for (long step = baseStep - TOTP_WINDOW_STEPS; step <= baseStep + TOTP_WINDOW_STEPS; step++) {
            var expected = TotpUtils.generate(secret, Instant.ofEpochSecond(step * TOTP_STEP_SECONDS));
            if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), codeBytes)) {
                return step;
            }
        }
        return null;
    }

    /**
     * 判断账号是否处于账号级累计锁定中（与登录共用同一锁定键，锁定期间拒绝动态码校验）
     *
     * @param account 账号
     * @return 已锁定返回true
     */
    private boolean isAccountLocked(String account) {
        return StringUtils.isNotEmpty(cacheService.getString(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + account));
    }

    /**
     * 动态码校验失败累计，达到阈值后临时锁定账号（阈值与锁定时长复用登录的账号级累计锁配置）
     *
     * @param account 账号
     */
    private void addFailCount(String account) {
        var lockCount = configService.getInteger(ConfigKey.ACCOUNT_LOCK_COUNT);
        if (lockCount == null) {
            lockCount = 5;
        }
        if (lockCount <= 0) {
            //阈值小于等于0表示不启用账号级累计锁
            return;
        }
        int lockMinutes = getAccountLockMinutes();
        var countKey = Constants.ACCOUNT_FAIL_COUNT_PRE_SYMBOLS + account;
        int count = cacheService.increment(countKey, 1, lockMinutes * 60);
        if (count >= lockCount) {
            cacheService.store(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + account, "1", lockMinutes * 60);
            cacheService.remove(countKey);
            log.warn("==> 账号[{}]动态码校验失败次数达到阈值[{}]，已临时锁定[{}]分钟", account, lockCount, lockMinutes);
        }
    }

    /**
     * 校验通过后清零失败累计与锁定计数
     *
     * @param account 账号
     */
    private void resetFailCount(String account) {
        cacheService.remove(Constants.ACCOUNT_FAIL_COUNT_PRE_SYMBOLS + account);
        cacheService.remove(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + account);
    }

    /**
     * 获取账号级累计锁定的时长（分钟），未配置时默认30分钟（与登录锁定同口径）
     *
     * @return 锁定时长（分钟）
     */
    private int getAccountLockMinutes() {
        var lockTime = configService.getInteger(ConfigKey.ACCOUNT_LOCK_TIME);
        return lockTime == null ? 30 : lockTime;
    }

    /**
     * 判断账号登录时是否需要校验动态码（已绑定令牌且登录验证开关未关闭；开关为空视为开启）
     *
     * @param user 账号实体
     * @return 需要动态码二次验证返回true
     */
    @Override
    public boolean isLoginRequired(UserEntity user) {
        return user != null && StringUtils.isNotEmpty(user.getTotpSecret())
                && !Boolean.FALSE.equals(user.getTotpLoginEnabled());
    }

    /**
     * 判断账号登录时是否需要校验动态码（按账号名路由普通用户与超管两张表）
     *
     * @param account 登录账号
     * @return 需要动态码二次验证返回true
     */
    @Override
    public boolean isLoginRequired(String account) {
        var user = userService.getByAccount(account);
        if (user != null) {
            return isLoginRequired(user);
        }
        return isLoginRequired(adminService.getByAccount(account));
    }

    /**
     * 获取当前登录账号实体（先查用户表，未命中再查超管表）
     *
     * @return 当前登录账号实体
     */
    private UserEntity getCurrentUser() {
        var loginId = AuthSupport.getLoginIdNotNull();
        var user = userService.getById(loginId);
        if (user != null) {
            return user;
        }
        var admin = adminService.getById(loginId);
        AssertUtils.notNull(admin, ValidMsg.USER_NOT_EXIST);
        return admin;
    }

    /**
     * 判断账号实体是否为超级管理员（超管实体为SysAdminEntity，普通用户为SysUserEntity）
     *
     * @param user 账号实体
     * @return 超级管理员返回true
     */
    private boolean isAdminUser(UserEntity user) {
        return user instanceof SysAdminEntity;
    }

    /**
     * 保存令牌密钥与登录验证开关（同列同一表达式更新，不受实体全列更新影响）
     *
     * @param id      账号ID
     * @param isAdmin 是否为超级管理员账号
     * @param secret  令牌密钥（Base32编码；null表示清除绑定）
     * @param enabled 登录验证开关
     */
    private void saveTotp(Long id, boolean isAdmin, String secret, Boolean enabled) {
        if (isAdmin) {
            db.updatable(SysAdminEntity.class)
                    .setColumns(admin -> {
                        admin.totpSecret().set(secret);
                        admin.totpLoginEnabled().set(enabled);
                    })
                    .whereById(id)
                    .executeRows();
        } else {
            db.updatable(SysUserEntity.class)
                    .setColumns(user -> {
                        user.totpSecret().set(secret);
                        user.totpLoginEnabled().set(enabled);
                    })
                    .whereById(id)
                    .executeRows();
        }
    }

    /**
     * 仅更新登录验证开关（不触碰密钥列，避免加解密字段的无谓往返）
     *
     * @param id      账号ID
     * @param isAdmin 是否为超级管理员账号
     * @param enabled 登录验证开关
     */
    private void saveLoginEnabled(Long id, boolean isAdmin, Boolean enabled) {
        if (isAdmin) {
            db.updatable(SysAdminEntity.class)
                    .setColumns(admin -> admin.totpLoginEnabled().set(enabled))
                    .whereById(id)
                    .executeRows();
        } else {
            db.updatable(SysUserEntity.class)
                    .setColumns(user -> user.totpLoginEnabled().set(enabled))
                    .whereById(id)
                    .executeRows();
        }
    }

    /**
     * 获取登录令牌绑定密钥的暂存有效期（秒），未配置或配置非正数时默认300秒
     *
     * @return 暂存有效期（秒）
     */
    private int getTotpBindExpire() {
        var expire = configService.getInteger(ConfigKey.TOTP_BIND_EXPIRE);
        if (expire == null || expire <= 0) {
            expire = 300;
        }
        return expire;
    }

    /**
     * 清除账号的登录失败计数与全部锁定（账号级累计锁与该账号的全部账号+IP黑名单，重置为未锁定时的初始值）
     *
     * @param account 账号
     */
    private void clearLoginLocks(String account) {
        // 清零双轨失败计数
        cacheService.remove(Constants.LOGIN_RETRY_COUNT_PRE_SYMBOLS + account);
        cacheService.remove(Constants.ACCOUNT_FAIL_COUNT_PRE_SYMBOLS + account);
        // 清除账号级累计锁
        cacheService.remove(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + account);
        // 清除该账号的全部账号+IP黑名单（同一账号可能残留多个IP的记录）
        var list = cacheService.getList(Constants.LOGIN_IP_BLACKLIST_PRE_SYMBOLS + "*");
        for (var cacheValue : list) {
            // getList 返回的键已还原为业务键（与 pattern 同一命名空间）
            var key = cacheValue.key;
            if (key.startsWith(Constants.LOGIN_IP_BLACKLIST_PRE_SYMBOLS + account + ":")) {
                cacheService.remove(key);
            }
        }
    }
}
