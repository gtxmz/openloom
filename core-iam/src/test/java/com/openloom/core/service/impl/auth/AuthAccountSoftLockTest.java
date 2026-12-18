package com.openloom.core.service.impl.auth;

import com.openloom.common.constant.Constants;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 账号软锁定钉子：锁定判断只读不续期（固定窗口），凭证校验通过后 resetRetryCount 一并清除锁定键
 */
class AuthAccountSoftLockTest {

    @Test
    void isAccountLockedDoesNotRenewTtl() {
        var store = new HashMap<String, String>();
        store.put(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + "alice", "1");
        var delayed = new ArrayList<String>();
        var service = serviceWith(store, delayed, new ArrayList<>());

        assertTrue(service.isAccountLocked("alice"));
        assertTrue(delayed.isEmpty(), "锁定判断不应续期，否则攻击者可无限延长锁定");
    }

    @Test
    void notLockedWhenKeyAbsent() {
        var service = serviceWith(new HashMap<>(), new ArrayList<>(), new ArrayList<>());
        assertFalse(service.isAccountLocked("alice"));
    }

    @Test
    void resetRetryCountClearsLockAndCounters() {
        var store = new HashMap<String, String>();
        store.put(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + "alice", "1");
        store.put(Constants.ACCOUNT_FAIL_COUNT_PRE_SYMBOLS + "alice", "4");
        store.put(Constants.LOGIN_RETRY_COUNT_PRE_SYMBOLS + "alice", "4");
        var removed = new ArrayList<String>();
        var service = serviceWith(store, new ArrayList<>(), removed);

        service.resetRetryCount("alice");

        assertTrue(removed.contains(Constants.ACCOUNT_LOCK_PRE_SYMBOLS + "alice"));
        assertTrue(store.isEmpty());
    }

    private static AuthService serviceWith(Map<String, String> store, List<String> delayed, List<String> removed) {
        var service = UnsafeAllocator.allocate(AuthService.class);
        service.cacheService = cacheStub(store, delayed, removed);
        return service;
    }

    private static ICacheService cacheStub(Map<String, String> store, List<String> delayed, List<String> removed) {
        return (ICacheService) Proxy.newProxyInstance(
                AuthAccountSoftLockTest.class.getClassLoader(),
                new Class<?>[]{ICacheService.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getString" -> store.getOrDefault((String) args[0], "");
                    case "delay" -> {
                        delayed.add((String) args[0]);
                        yield null;
                    }
                    case "remove" -> {
                        removed.add((String) args[0]);
                        store.remove((String) args[0]);
                        yield null;
                    }
                    case "toString" -> "cacheStub";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }
}
