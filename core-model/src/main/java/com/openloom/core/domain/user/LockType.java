package com.openloom.core.domain.user;

/**
 * 登录锁定类型（双轨锁定：账号+IP级锁与账号级累计锁并存）
 */
public enum LockType {
    /**
     * 账号+IP级锁定：失败达到open-loom.login.retry-count后锁定该账号在该IP的登录
     */
    IP_ACCOUNT,
    /**
     * 账号级累计锁定：失败累计达到open-loom.login.account-lock-count后锁定该账号（与IP无关，换IP不可绕过）
     */
    ACCOUNT
}
