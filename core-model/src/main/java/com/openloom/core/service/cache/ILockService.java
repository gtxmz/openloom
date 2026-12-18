package com.openloom.core.service.cache;

import com.openloom.common.domain.common.LockType;
import com.openloom.core.listener.LockedListener;
import com.openloom.core.listener.LockedVoidListener;

import java.util.concurrent.TimeUnit;

/**
 * 同步锁接口，支持集群模式，暂时只设计了可重入锁与读写锁，能覆盖大部分场景
 */
public interface ILockService {
    <T> T tryLock(String key, long time, TimeUnit unit, LockedListener<T> listener);
    <T> T tryLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener);
    void tryLock(String key, long time, TimeUnit unit, LockedVoidListener listener);
    void tryLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener);
    <T> T tryLock(String key, LockedListener<T> listener);
    <T> T tryLock(String key, String name, LockedListener<T> listener);
    void tryLock(String key, LockedVoidListener listener);
    void tryLock(String key, String name, LockedVoidListener listener);
    <T> T tryFairLock(String key, long time, TimeUnit unit, LockedListener<T> listener);
    <T> T tryFairLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener);
    void tryFairLock(String key, long time, TimeUnit unit, LockedVoidListener listener);
    void tryFairLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener);
    <T> T tryFairLock(String key, LockedListener<T> listener);
    <T> T tryFairLock(String key, String name, LockedListener<T> listener);
    void tryFairLock(String key, LockedVoidListener listener);
    void tryFairLock(String key, String name, LockedVoidListener listener);
    void tryReadLock(String key, long time, TimeUnit unit, LockedVoidListener listener);
    void tryReadLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener);
    <T> T tryReadLock(String key, long time, TimeUnit unit, LockedListener<T> listener);
    <T> T tryReadLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener);
    void tryReadLock(String key, LockedVoidListener listener);
    void tryReadLock(String key, String name, LockedVoidListener listener);
    <T> T tryReadLock(String key, LockedListener<T> listener);
    <T> T tryReadLock(String key, String name, LockedListener<T> listener);
    void tryWriteLock(String key, long time, TimeUnit unit, LockedVoidListener listener);
    void tryWriteLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener);
    <T> T tryWriteLock(String key, long time, TimeUnit unit, LockedListener<T> listener);
    <T> T tryWriteLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener);
    void tryWriteLock(String key, LockedVoidListener listener);
    void tryWriteLock(String key, String name, LockedVoidListener listener);
    <T> T tryWriteLock(String key, LockedListener<T> listener);
    <T> T tryWriteLock(String key, String name, LockedListener<T> listener);
    <T> T tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedListener<T> listener);
    void tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedVoidListener listener);
}
