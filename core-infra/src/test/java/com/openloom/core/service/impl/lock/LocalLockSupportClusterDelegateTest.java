package com.openloom.core.service.impl.lock;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地锁委托分布式锁判定钉子：仅集群模式、存在分布式锁服务且当前线程未处于委托中时委托，
 * 分布式锁实现内部复用本工具类时不得二次委托造成无限递归。
 */
class LocalLockSupportClusterDelegateTest {

    @Test
    void clusterModeWithLockServiceDelegates() {
        assertTrue(LocalLockSupport.shouldClusterDelegate(true, true, false));
    }

    @Test
    void standaloneModeStaysLocal() {
        assertFalse(LocalLockSupport.shouldClusterDelegate(false, true, false));
    }

    @Test
    void missingLockServiceStaysLocal() {
        assertFalse(LocalLockSupport.shouldClusterDelegate(true, false, false));
    }

    @Test
    void reentrantDelegationStaysLocal() {
        assertFalse(LocalLockSupport.shouldClusterDelegate(true, true, true));
    }
}
