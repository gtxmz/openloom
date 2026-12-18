package com.openloom.cluster.service;

import com.openloom.common.exception.LockException;
import com.openloom.common.exception.LockTimeoutException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.constant.LockConfig;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.domain.common.LockType;
import com.openloom.core.listener.LockedListener;
import com.openloom.core.listener.LockedVoidListener;
import com.openloom.core.service.user.IAdminService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.impl.lock.LockKeySupport;
import com.openloom.core.utils.TaskUtils;
import lombok.Data;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import static com.openloom.core.service.impl.lock.LocalLockSupport.*;

@XSlf4j
@Component
public class DistributedLockService implements ILockService {
    @Inject
    protected RedissonClient client;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IUserService userService;
    @Inject
    protected IAdminService adminService;
    protected final int LOCK_STRUCT_TIMEOUT = 3600;

    /**
     * 锁的附加信息（加锁人、业务名、最后加锁时间）
     * 本类将锁结构存放在缓存中，由 LOCK_STRUCT_TIMEOUT 自动过期，故不需要引用计数与定期清理；
     * 每次取锁都是从缓存反序列化出的新对象，不存在多个线程共享同一个LockStruct实例的情况
     */
    @Data
    protected static class LockStruct {
        private LocalDateTime time = LocalDateTime.now();
        private Long userId;
        private String taskName;
    }

    /**
     * 尝试上锁普通锁（可重入锁）并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Override
    public <T> T tryLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, null, LockType.NORMAL, time, unit, listener);
    }

    /**
     * 尝试上锁普通锁（可重入锁）并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Override
    public <T> T tryLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, LockType.NORMAL, time, unit, listener);
    }

    /**
     * 尝试上普通锁（可重入锁）并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    @Override
    public void tryLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, null, LockType.NORMAL, time, unit, listener);
    }

    /**
     * 尝试上普通锁（可重入锁）并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    @Override
    public void tryLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, name, LockType.NORMAL, time, unit, listener);
    }

    /**
     * 尝试上普通锁（可重入锁）并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Override
    public <T> T tryLock(String key, LockedListener<T> listener) {
        return tryLock(key, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上普通锁（可重入锁）并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Override
    public <T> T tryLock(String key, String name, LockedListener<T> listener) {
        return tryLock(key, name, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上普通锁（可重入锁）并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    @Override
    public void tryLock(String key, LockedVoidListener listener) {
        tryLock(key, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上普通锁（可重入锁）并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     */
    @Override
    public void tryLock(String key, String name, LockedVoidListener listener) {
        tryLock(key, name, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    @Override
    public <T> T tryFairLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, null, LockType.FAIR, time, unit, listener);
    }

    @Override
    public <T> T tryFairLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, LockType.FAIR, time, unit, listener);
    }

    @Override
    public void tryFairLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, null, LockType.FAIR, time, unit, listener);
    }

    @Override
    public void tryFairLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, name, LockType.FAIR, time, unit, listener);
    }

    @Override
    public <T> T tryFairLock(String key, LockedListener<T> listener) {
        return tryLock(key, null, LockType.FAIR, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    @Override
    public <T> T tryFairLock(String key, String name, LockedListener<T> listener) {
        return tryLock(key, name, LockType.FAIR, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    @Override
    public void tryFairLock(String key, LockedVoidListener listener) {
        tryLock(key, null, LockType.FAIR, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    @Override
    public void tryFairLock(String key, String name, LockedVoidListener listener) {
        tryLock(key, name, LockType.FAIR, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    @Override
    public void tryReadLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, null, LockType.READ, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    @Override
    public void tryReadLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, name, LockType.READ, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Override
    public <T> T tryReadLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, null, LockType.READ, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Override
    public <T> T tryReadLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, LockType.READ, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    @Override
    public void tryReadLock(String key, LockedVoidListener listener) {
        tryLock(key, null, LockType.READ, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     */
    @Override
    public void tryReadLock(String key, String name, LockedVoidListener listener) {
        tryLock(key, name, LockType.READ, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    @Override
    public <T> T tryReadLock(String key, LockedListener<T> listener) {
        return tryLock(key, null, LockType.READ, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    @Override
    public <T> T tryReadLock(String key, String name, LockedListener<T> listener) {
        return tryLock(key, name, LockType.READ, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    @Override
    public void tryWriteLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, null, LockType.WRITE, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    @Override
    public void tryWriteLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, name, LockType.WRITE, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Override
    public <T> T tryWriteLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, null, LockType.WRITE, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Override
    public <T> T tryWriteLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, LockType.WRITE, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    @Override
    public void tryWriteLock(String key, LockedVoidListener listener) {
        tryLock(key, null, LockType.WRITE, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     */
    @Override
    public void tryWriteLock(String key, String name, LockedVoidListener listener) {
        tryLock(key, name, LockType.WRITE, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    @Override
    public <T> T tryWriteLock(String key, LockedListener<T> listener) {
        return tryLock(key, null, LockType.WRITE, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     */
    @Override
    public <T> T tryWriteLock(String key, String name, LockedListener<T> listener) {
        return tryLock(key, name, LockType.WRITE, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上锁并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param type     锁的类型
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Override
    public <T> T tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, type, time, unit, listener, null);
    }

    /**
     * 尝试上锁并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param type     锁的类型
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    @Override
    public void tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, name, type, time, unit, null, listener);
    }

    /**
     * 租户隔离后的锁键：规则统一收口在 core-infra 的 LockKeySupport，@Lock 与 @DbLock 共用
     */
    static String tenantScopedKey(String key) {
        return LockKeySupport.tenantScopedKey(key);
    }

    private void checkInit() {
        if (cacheService == null) {
            cacheService = BeanUtils.getBean(ICacheService.class);
        }
    }

    private <T> T tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedListener<T> l1, LockedVoidListener l2) {
        AssertUtils.notEmpty(key, "Lockkey不能为空");
        String newKey = tenantScopedKey(key);
        checkInit();
        //lockStruct存放在缓存中，而cacheService已经会对非sys_开头的key自动添加compId，
        //所以读取与保存锁结构时传递的都是key而不是newKey（newKey已含compId，再传会被重复拼接一次）
        var lockStruct = getLockStruct(key, type);
        if (lockStruct == null) {
            throw new LockException();
        }
        RLock lock = switch (type) {
            case NORMAL -> client.getLock(newKey);
            case FAIR -> client.getFairLock(newKey);
            case READ -> client.getReadWriteLock(newKey).readLock();
            case WRITE -> client.getReadWriteLock(newKey).writeLock();
        };
        try {
            if (time > 0) {
                log.debug("尝试对{}上锁，类型:{}，等待时间：{}", newKey, type, time);
                if (lock.tryLock(time, unit)) {
                    log.debug("成功获取锁");
                    lockStruct.setTime(LocalDateTime.now());
                    lockStruct.setUserId(AuthSupport.getLoginId());
                    lockStruct.setTaskName(TaskUtils.getTaskName());
                    saveLockStruct(key, lockStruct, type);
                    if (l1 != null) {
                        return l1.onLocked();
                    } else {
                        l2.onLocked();
                    }
                } else {
                    log.debug("获取锁超时");
                    lockTimeout(name, lockStruct);
                }
            } else {
                log.debug("尝试对{}上锁，类型:{}，持续等待", newKey, type);
                lock.lock();
                log.debug("成功获取锁");
                lockStruct.setTime(LocalDateTime.now());
                lockStruct.setUserId(AuthSupport.getLoginId());
                lockStruct.setTaskName(TaskUtils.getTaskName());
                saveLockStruct(key, lockStruct, type);
                if (l1 != null) {
                    return l1.onLocked();
                } else {
                    l2.onLocked();
                }
            }
        } catch (Throwable e) {
            expHandler(e);
        } finally {
            tryUnLock(lock);
        }
        return null;
    }

    protected LockStruct getLock(String key, LockType type) {
        if (StringUtils.isEmpty(key)) {
            return null;
        }
        var cacheKey = switch (type) {
            case NORMAL -> key + ":lockStruct";
            case READ, WRITE -> key + ":rwLockStruct";
            case FAIR -> key + ":fairLockStruct";
        };
        var struct = cacheService.get(cacheKey, LockStruct.class);
        if (struct == null) {
            struct = new LockStruct();
            cacheService.store(cacheKey, struct, LOCK_STRUCT_TIMEOUT);
        } else {
            cacheService.delay(cacheKey, LOCK_STRUCT_TIMEOUT);
        }
        return struct;
    }

    protected void lockTimeout(String name, LockStruct lockStruct) {
        name = StringUtils.isEmpty(name) ? "" : "[" + name + "]";
        String userName = "";
        if (lockStruct.getUserId() != null) {
            if (userService != null) {
                var user = userService.getByIdWithDeleted(lockStruct.getUserId());
                if (user == null) {
                    if (adminService != null) {
                        var admin = adminService.getById(lockStruct.getUserId());
                        if (admin != null) {
                            userName = admin.getAccount() + "(" + admin.getName() + ")";
                        }
                    } else {
                        log.error("未获取到Bean:IAdminService");
                    }
                } else {
                    userName = user.getAccount() + "(" + user.getName() + (user.getDeleted() ? ",已删除" : "") + ")";
                }
            } else {
                log.error("未获取到Bean:IUserService");
            }
        }
        String taskName = lockStruct.getTaskName();
        if (StringUtils.isNotEmpty(taskName)) {
            if (StringUtils.isNotEmpty(userName)) {
                taskName = "定时任务[" + taskName + "](由" + userName + "触发)";
            } else {
                taskName = "定时任务[" + taskName + "]";
            }
        }
        if (StringUtils.isEmpty(userName)) {
            userName = "其他用户";
        }
        throw new LockTimeoutException("数据" + name + "被" + (StringUtils.isEmpty(taskName) ? userName : taskName) + "锁定，请稍后再试");
    }

    protected LockStruct getLockStruct(String key, LockType type) {
        AssertUtils.notEmpty(key, "锁的key不能为空");
        //锁结构存放在缓存中并由LOCK_STRUCT_TIMEOUT自动过期，本类没有定期清理任务，
        //所以取锁结构不需要与其他动作互斥（不再使用分布式读写锁，省去每次取锁额外的Redis往返）
        return getLock(key, type);
    }


    protected void saveLockStruct(String key, LockStruct struct, LockType type) {
        if (StringUtils.isNotEmpty(key) && struct != null && type != null) {
            if (type == LockType.NORMAL) {
                cacheService.store(key + ":lockStruct", struct, LOCK_STRUCT_TIMEOUT);
            } else if (type == LockType.READ || type == LockType.WRITE) {
                cacheService.store(key + ":rwLockStruct", struct, LOCK_STRUCT_TIMEOUT);
            } else if (type == LockType.FAIR) {
                cacheService.store(key + ":fairLockStruct", struct, LOCK_STRUCT_TIMEOUT);
            } else {
                log.error("未知锁类型");
            }
        }
    }

    protected void tryUnLock(RLock... locks) {
        for (var l : locks) {
            if (l != null) {
                try {
                    if (l.isHeldByCurrentThread()) {
                        l.unlock();
                    }
                } catch (Throwable _) {
                }
            }
        }
    }
}
