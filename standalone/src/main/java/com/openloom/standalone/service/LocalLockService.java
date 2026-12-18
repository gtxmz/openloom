package com.openloom.standalone.service;

import com.openloom.common.domain.common.LockType;
import com.openloom.core.listener.LockedListener;
import com.openloom.core.listener.LockedVoidListener;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.impl.lock.LocalLockSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;

import java.util.concurrent.TimeUnit;

@XSlf4j
@Component
public class LocalLockService implements ILockService {
    @Override
    public <T> T tryLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
        return LocalLockSupport.tryLock(key, time, unit, listener);
    }

    @Override
    public <T> T tryLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return LocalLockSupport.tryLock(key, name, time, unit, listener);
    }

    @Override
    public void tryLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        LocalLockSupport.tryLock(key, time, unit, listener);
    }

    @Override
    public void tryLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        LocalLockSupport.tryLock(key, name, time, unit, listener);
    }

    @Override
    public <T> T tryLock(String key, LockedListener<T> listener) {
        return LocalLockSupport.tryLock(key, listener);
    }

    @Override
    public <T> T tryLock(String key, String name, LockedListener<T> listener) {
        return LocalLockSupport.tryLock(key, name, listener);
    }

    @Override
    public void tryLock(String key, LockedVoidListener listener) {
        LocalLockSupport.tryLock(key, listener);
    }

    @Override
    public void tryLock(String key, String name, LockedVoidListener listener) {
        LocalLockSupport.tryLock(key, name, listener);
    }

    @Override
    public <T> T tryFairLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
        return LocalLockSupport.tryFairLock(key, time, unit, listener);
    }

    @Override
    public <T> T tryFairLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return LocalLockSupport.tryFairLock(key, name, time, unit, listener);
    }

    @Override
    public void tryFairLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        LocalLockSupport.tryFairLock(key, time, unit, listener);
    }

    @Override
    public void tryFairLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        LocalLockSupport.tryFairLock(key, name, time, unit, listener);
    }

    @Override
    public <T> T tryFairLock(String key, LockedListener<T> listener) {
        return LocalLockSupport.tryFairLock(key, listener);
    }

    @Override
    public <T> T tryFairLock(String key, String name, LockedListener<T> listener) {
        return LocalLockSupport.tryFairLock(key, name, listener);
    }

    @Override
    public void tryFairLock(String key, LockedVoidListener listener) {
        LocalLockSupport.tryFairLock(key, listener);
    }

    @Override
    public void tryFairLock(String key, String name, LockedVoidListener listener) {
        LocalLockSupport.tryFairLock(key, name, listener);
    }

    @Override
    public void tryReadLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        LocalLockSupport.tryReadLock(key, time, unit, listener);
    }

    @Override
    public void tryReadLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        LocalLockSupport.tryReadLock(key, name, time, unit, listener);
    }

    @Override
    public <T> T tryReadLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
        return LocalLockSupport.tryReadLock(key, time, unit, listener);
    }

    @Override
    public <T> T tryReadLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return LocalLockSupport.tryReadLock(key, name, time, unit, listener);
    }

    @Override
    public void tryReadLock(String key, LockedVoidListener listener) {
        LocalLockSupport.tryReadLock(key, listener);
    }

    @Override
    public void tryReadLock(String key, String name, LockedVoidListener listener) {
        LocalLockSupport.tryReadLock(key, name, listener);
    }

    @Override
    public <T> T tryReadLock(String key, LockedListener<T> listener) {
        return LocalLockSupport.tryReadLock(key, listener);
    }

    @Override
    public <T> T tryReadLock(String key, String name, LockedListener<T> listener) {
        return LocalLockSupport.tryReadLock(key, name, listener);
    }

    @Override
    public void tryWriteLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        LocalLockSupport.tryWriteLock(key, time, unit, listener);
    }

    @Override
    public void tryWriteLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        LocalLockSupport.tryWriteLock(key, name, time, unit, listener);
    }

    @Override
    public <T> T tryWriteLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
        return LocalLockSupport.tryWriteLock(key, time, unit, listener);
    }

    @Override
    public <T> T tryWriteLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return LocalLockSupport.tryWriteLock(key, name, time, unit, listener);
    }

    @Override
    public void tryWriteLock(String key, LockedVoidListener listener) {
        LocalLockSupport.tryWriteLock(key, listener);
    }

    @Override
    public void tryWriteLock(String key, String name, LockedVoidListener listener) {
        LocalLockSupport.tryWriteLock(key, name, listener);
    }

    @Override
    public <T> T tryWriteLock(String key, LockedListener<T> listener) {
        return LocalLockSupport.tryWriteLock(key, listener);
    }

    @Override
    public <T> T tryWriteLock(String key, String name, LockedListener<T> listener) {
        return LocalLockSupport.tryWriteLock(key, name, listener);
    }

    @Override
    public <T> T tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedListener<T> listener) {
        return LocalLockSupport.tryLock(key, name, type, time, unit, listener);
    }

    @Override
    public void tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedVoidListener listener) {
        LocalLockSupport.tryLock(key, name, type, time, unit, listener);
    }
}
