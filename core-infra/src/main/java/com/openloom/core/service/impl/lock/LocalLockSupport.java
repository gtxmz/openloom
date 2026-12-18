package com.openloom.core.service.impl.lock;

import com.openloom.common.constant.LockConfig;
import com.openloom.common.domain.common.LockType;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.LockException;
import com.openloom.common.exception.LockTimeoutException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.listener.LockedListener;
import com.openloom.core.listener.LockedVoidListener;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.user.IAdminService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.TaskUtils;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.XSlf4j;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import com.openloom.common.annotation.JsonField;
import org.noear.solon.validation.ValidatorException;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 单机版锁的工具类
 * 提供了非公平锁（可重入）及读写锁，基本能覆盖绝大多数的场景
 */
@XSlf4j
public class LocalLockSupport {
    //普通锁与读写锁统一放在同一key空间：普通锁/NORMAL/FAIR映射到读写锁的写锁，
    //保证同一key的普通锁与读写锁互斥（原先两套map各自加锁会同时进入临界区）
    private final static Map<String, LockStruct> lockStructMap = new ConcurrentHashMap<>();
    // 清理过期数据时不再使用全局锁：每个key的“取对象+引用计数递增”与“判定+移除”都通过ConcurrentHashMap的
    // compute/computeIfPresent在同一key上原子完成，既不会误删刚被借用的锁对象，也不会阻塞其他key的加锁
    private static IUserService userService;
    private static IAdminService adminService;
    /**
     * 分布式锁服务（集群模式下用于把直调本工具类的业务点自动升级为跨节点互斥）
     */
    private static volatile ILockService lockService;
    /**
     * 本线程正在委托分布式锁的标记：分布式锁实现内部复用本工具类时不再二次委托，避免无限递归
     */
    private static final ThreadLocal<Boolean> CLUSTER_DELEGATING = new ThreadLocal<>();

    static {
        bindBean(IUserService.class, bean -> userService = bean);
        bindBean(IAdminService.class, bean -> adminService = bean);
        bindBean(ILockService.class, bean -> lockService = bean);
    }

    /**
     * 获取Bean并绑定，无容器环境（单测、纯工具调用）下获取失败时静默退化：
     * 拿不到分布式锁服务即按单机本地锁执行，避免静态初始化抛错导致本类整体不可用
     */
    private static <T> void bindBean(Class<T> type, java.util.function.Consumer<T> binder) {
        try {
            BeanUtils.getBeanAsync(type, binder);
        } catch (RuntimeException e) {
            log.warn("获取Bean[{}]失败，相关能力退化为单机模式:{}", type.getSimpleName(), e.getMessage());
        }
    }

    /**
     * 尝试上锁非公平锁（可重入）并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Nullable
    public static <T> T tryLock(@NonNull String key, long time, @NonNull TimeUnit unit, @NonNull LockedListener<T> listener) {
        return tryLock(key, null, LockType.NORMAL, time, unit, listener);
    }

    /**
     * 尝试上锁非公平锁（可重入）并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Nullable
    public static <T> T tryLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, LockType.NORMAL, time, unit, listener);
    }

    /**
     * 尝试上非公平锁（可重入）并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    public static void tryLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, null, LockType.NORMAL, time, unit, listener);
    }

    /**
     * 尝试上非公平锁（可重入）并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    public static void tryLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, name, LockType.NORMAL, time, unit, listener);
    }

    /**
     * 尝试上非公平锁（可重入）并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Nullable
    public static <T> T tryLock(String key, LockedListener<T> listener) {
        return tryLock(key, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上非公平锁（可重入）并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Nullable
    public static <T> T tryLock(String key, String name, LockedListener<T> listener) {
        return tryLock(key, name, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上非公平锁（可重入）并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    public static void tryLock(String key, LockedVoidListener listener) {
        tryLock(key, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上非公平锁（可重入）并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     */
    public static void tryLock(String key, String name, LockedVoidListener listener) {
        tryLock(key, name, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上公平锁（可重入）并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    @Nullable
    public static <T> T tryFairLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, null, LockType.FAIR, time, unit, listener);
    }

    /**
     * 尝试上公平锁（可重入）并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    @Nullable
    public static <T> T tryFairLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, LockType.FAIR, time, unit, listener);
    }

    /**
     * 尝试上公平锁（可重入）并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    public static void tryFairLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, null, LockType.FAIR, time, unit, listener);
    }

    /**
     * 尝试上公平锁（可重入）并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    public static void tryFairLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, name, LockType.FAIR, time, unit, listener);
    }

    /**
     * 尝试上公平锁（可重入）并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Nullable
    public static <T> T tryFairLock(String key, LockedListener<T> listener) {
        return tryLock(key, null, LockType.FAIR, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上公平锁（可重入）并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Nullable
    public static <T> T tryFairLock(String key, String name, LockedListener<T> listener) {
        return tryLock(key, name, LockType.FAIR, LockConfig.DEFAULT_TIME, LockConfig.   DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上公平锁（可重入）并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    public static void tryFairLock(String key, LockedVoidListener listener) {
        tryLock(key, null, LockType.FAIR, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上公平锁（可重入）并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     */
    public static void tryFairLock(String key, String name, LockedVoidListener listener) {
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
    public static void tryReadLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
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
    public static void tryReadLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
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
    @Nullable
    public static <T> T tryReadLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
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
    @Nullable
    public static <T> T tryReadLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, LockType.READ, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    public static void tryReadLock(String key, LockedVoidListener listener) {
        tryLock(key, null, LockType.READ, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     */
    public static void tryReadLock(String key, String name, LockedVoidListener listener) {
        tryLock(key, name, LockType.READ, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    @Nullable
    public static <T> T tryReadLock(String key, LockedListener<T> listener) {
        return tryLock(key, null, LockType.READ, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的读锁并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    @Nullable
    public static <T> T tryReadLock(String key, String name, LockedListener<T> listener) {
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
    public static void tryWriteLock(String key, long time, TimeUnit unit, LockedVoidListener listener) {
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
    public static void tryWriteLock(String key, String name, long time, TimeUnit unit, LockedVoidListener listener) {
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
    @Nullable
    public static <T> T tryWriteLock(String key, long time, TimeUnit unit, LockedListener<T> listener) {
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
    @Nullable
    public static <T> T tryWriteLock(String key, String name, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, LockType.WRITE, time, unit, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    public static void tryWriteLock(String key, LockedVoidListener listener) {
        tryLock(key, null, LockType.WRITE, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（使用默认的等待时间，无返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     */
    public static void tryWriteLock(String key, String name, LockedVoidListener listener) {
        tryLock(key, name, LockType.WRITE, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param listener 回调函数
     */
    @Nullable
    public static <T> T tryWriteLock(String key, LockedListener<T> listener) {
        return tryLock(key, null, LockType.WRITE, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上读写锁中的写锁并执行相关代码（使用默认的等待时间，有返回值）
     *
     * @param key      锁的key
     * @param name     业务名
     * @param listener 回调函数
     */
    @Nullable
    public static <T> T tryWriteLock(String key, String name, LockedListener<T> listener) {
        return tryLock(key, name, LockType.WRITE, LockConfig.DEFAULT_TIME, LockConfig.DEFAULT_TIME_UNIT, listener);
    }

    /**
     * 尝试上非公平锁（可重入）并执行相关代码（无返回值）
     *
     * @param key      锁的key
     * @param type     锁的类型
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     */
    public static void tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedVoidListener listener) {
        tryLock(key, name, type, time, unit, null, listener);
    }

    private static void lockTimeout(String name, LockStruct lockStruct) {
        throw new LockTimeoutException(timeoutMessage(name, lockStruct.getUserId(), lockStruct.getTaskName()));
    }

    /**
     * 构造锁等待超时提示，@Lock 与 @DbLock 共用同一文案风格
     *
     * @param name     业务名
     * @param userId   持锁人ID
     * @param taskName 持锁定时任务名
     * @return 锁等待超时提示
     */
    public static String timeoutMessage(String name, Long userId, String taskName) {
        name = StringUtils.isEmpty(name) ? "" : "[" + name + "]";
        String userName = "";
        if (userId != null) {
            if (userService != null) {
                var user = userService.getByIdWithDeleted(userId);
                if (user == null) {
                    if (adminService != null) {
                        var admin = adminService.getById(userId);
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
        return "数据" + name + "被" + (StringUtils.isEmpty(taskName) ? userName : taskName) + "锁定，请稍后再试";
    }

    /**
     * 尝试上锁非公平锁（可重入）并执行相关代码（有返回值）
     *
     * @param key      锁的key
     * @param type     锁的类型
     * @param time     等待时长，若小于等于0则一直等待
     * @param unit     时间单位
     * @param listener 回调函数
     * @return 回调函数的返回值
     */
    @Nullable
    public static <T> T tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedListener<T> listener) {
        return tryLock(key, name, type, time, unit, listener, null);
    }

    @Nullable
    private static <T> T tryLock(String key, String name, LockType type, long time, TimeUnit unit, LockedListener<T> l1, LockedVoidListener l2) {
        //集群模式下由分布式锁自动接管（业务直调本工具类也不会退化为单JVM互斥）；单机/无Redis部署保持本地锁
        if (shouldClusterDelegate(key)) {
            //原样传业务key：租户前缀由分布式锁实现统一拼接，避免与本类的本地前缀不一致导致同名业务key锁不到一起
            CLUSTER_DELEGATING.set(Boolean.TRUE);
            try {
                if (l1 != null) {
                    return lockService.tryLock(key, name, type, time, unit, l1);
                }
                lockService.tryLock(key, name, type, time, unit, l2);
                return null;
            } finally {
                CLUSTER_DELEGATING.remove();
            }
        }
        //无租户上下文（定时任务、事件线程等）时getCompId()为null，统一补固定sys:前缀，避免拼出null:命名空间
        String tenantPrefix = AuthSupport.getCompId() == null ? "sys" : String.valueOf(AuthSupport.getCompId());
        String newKey = key.startsWith("sys_") ? key : tenantPrefix + ":" + key;
        var lockStruct = getLock(newKey, type);
        if (lockStruct == null) {
            throw new LockException();
        }
        Lock lock = switch (type) {
            case NORMAL, FAIR, WRITE -> lockStruct.getReadWriteLock().writeLock();
            case READ -> lockStruct.getReadWriteLock().readLock();
        };
        boolean lockSuccess = false;
        try {
            if (time > 0) {
                if (lock.tryLock(time, unit)) {
                    lockSuccess = true;
                    lockStruct.setThread(Thread.currentThread());
                    lockStruct.setTime(LocalDateTime.now());
                    lockStruct.setUserId(AuthSupport.getLoginId());
                    lockStruct.setTaskName(TaskUtils.getTaskName());
                    if (l1 != null) {
                        return l1.onLocked();
                    } else {
                        l2.onLocked();
                    }
                } else {
                    log.warn("锁[{},{}]超时",newKey,type);
                    lockTimeout(name, lockStruct);
                }
            } else {
                lock.lock();
                lockSuccess = true;
                lockStruct.setThread(Thread.currentThread());
                lockStruct.setTime(LocalDateTime.now());
                lockStruct.setUserId(AuthSupport.getLoginId());
                lockStruct.setTaskName(TaskUtils.getTaskName());
                if (l1 != null) {
                    return l1.onLocked();
                } else {
                    l2.onLocked();
                }
            }
        } catch (Throwable e) {
            expHandler(e);
        } finally {
            //先解锁并刷新最后使用时间，最后归还锁对象的引用计数（归零后清理任务才可能回收该对象）
            unlockStruct(lockSuccess ? lockStruct : null, lock);
            lockStruct.release();
        }
        return null;
    }

    /**
     * 根据key及类型获取对应的锁结构（为null时抛出异常）
     * <p>所有类型共用同一key下的一把读写锁：普通锁/NORMAL/FAIR取写锁（可重入、独占），
     * READ取读锁，从而保证同一key的不同锁类型之间真正互斥</p>
     *
     * @param key  锁的key
     * @param type 锁的类型
     * @return 锁的对象
     */
    @Nullable
    @Contract(value = "null,_->fail")
    private static LockStruct getLock(@Nullable String key, @NonNull LockType type) {
        AssertUtils.notEmpty(key, "锁的key不能为空");
        boolean fair = type == LockType.FAIR;
        //在compute内完成“取/建锁对象+引用计数递增”：compute与清理任务的computeIfPresent对同一key互斥，
        //因此不会出现“刚取到锁对象”与“判定无人引用并移除”并发的情况
        return lockStructMap.compute(key, (_, old) -> {
            var struct = old == null ? new LockStruct(new ReentrantReadWriteLock(fair)) : old;
            struct.retain();
            return struct;
        });
    }

    /**
     * 清除24小时前的过期数据
     * 假如以某业务单据的ID为key加锁则长期运行后会导致本类的map非常大，需要定期清理
     */
    public static void clearExpiredData() {
        clearExpiredData(24);
    }

    /**
     * 清除hours小时前的过期数据
     * 假如以某业务单据的ID为key加锁则长期运行后会导致本类的map非常大，需要定期清理
     * 过期判定依据为最后一次加锁/解锁时间，且要求该锁对象的引用计数为0（无任何线程持有或即将持有）
     *
     * @param hours 小时数
     */
    public static void clearExpiredData(int hours) {
        AssertUtils.isTrue(hours > 0, "清理的小时数必须大于0");
        long startTime = System.currentTimeMillis();
        try {
            var cutoff = LocalDateTime.now().minusHours(hours);
            int removed = removeExpired(lockStructMap, cutoff);
            log.info("LocalLockSupport.clearExpiredData清理完成:移除{}个锁对象，剩余{}个，耗时{}ms",
                    removed, lockStructMap.size(), System.currentTimeMillis() - startTime);
        } catch (Throwable e) {
            log.error("LocalLockSupport.clearExpiredData执行异常", e);
        }
    }

    /**
     * 移除map中已过期的锁对象
     * 不使用全局锁：先按引用计数粗筛，再在computeIfPresent（同一key上原子）内复核后移除，
     * 与getLock中的compute（取对象+引用计数递增）在同一key上互斥，
     * 既不会误删刚被借用的对象，也不会阻塞其他key的加锁
     *
     * @param lockStructMap 锁对象map
     * @param cutoff        过期时间线
     * @return 移除的数量
     */
    private static int removeExpired(@NonNull Map<String, LockStruct> lockStructMap, @NonNull LocalDateTime cutoff) {
        int removed = 0;
        for (var key : lockStructMap.keySet()) {
            var struct = lockStructMap.get(key);
            //粗筛：未过期时连computeIfPresent都不必发起
            if (struct == null || !struct.isExpired(cutoff)) {
                continue;
            }
            if (lockStructMap.computeIfPresent(key, (_, old) -> old.isExpired(cutoff) ? null : old) == null) {
                removed++;
            }
        }
        return removed;
    }

    /**
     * 判断本次加锁是否需要委托给分布式锁：集群模式且已获得分布式锁服务时全部委托，
     * 避免无租户上下文的业务锁在小缓存/回填等场景退化为单JVM互斥；本线程已在委托中时不再委托
     *
     * @param key 锁的key
     * @return 需要委托返回 true
     */
    private static boolean shouldClusterDelegate(String key) {
        return shouldClusterDelegate(ClusterUtils.isClusterMode(), lockService != null,
                Boolean.TRUE.equals(CLUSTER_DELEGATING.get()));
    }

    static boolean shouldClusterDelegate(boolean clusterMode, boolean hasLockService, boolean delegating) {
        //分布式锁实现内对无租户上下文的非sys_键统一补sys:前缀，与本地锁前缀规则一致
        return hasLockService && clusterMode && !delegating;
    }

    /**
     * 处理加锁或锁内代码抛出的异常，中断恢复标记后抛明确的业务异常
     *
     * @param e 待处理的异常
     */
    public static void expHandler(@NonNull Throwable e) {
        if (e instanceof InterruptedException) {
            //恢复中断标记：上层的停机/取消语义必须继续传递，同时给调用方一个明确的业务异常
            Thread.currentThread().interrupt();
            log.error("等待锁时线程被中断，操作已取消:{}", e.getMessage());
            throw new LockException("等待锁时线程被中断，操作已取消");
        }
        if (e instanceof BusinessException en) {
            log.error("同步锁中的代码抛出异常:{}", e.getMessage());
            throw en;
        } else if (e instanceof ValidatorException ev) {
            log.error("同步锁中的代码抛出参数校验异常:{}", e.getMessage());
            throw ev;
        } else {
            log.error("加锁或执行锁中的代码异常", e);
            throw new RuntimeException(e);
        }
    }

    /**
     * 解锁并把锁对象的最后使用时间刷新为当前时间（未成功加锁时lockStruct为null）
     * 注意此处直接使用传进来的锁对象，不再根据key回查map：
     * 清理任务回收旧对象后同一key可能已重建新对象，回查会错误地修改新对象的状态
     */
    private static void unlockStruct(@Nullable LockStruct lockStruct, Lock... locks) {
        tryUnLock(locks);
        if (lockStruct != null) {
            //解锁后刷新最后使用时间，清理任务据此判断该key是否长期未被使用
            lockStruct.setTime(LocalDateTime.now());
        }
    }

    private static void tryUnLock(Lock... locks) {
        for (var l : locks) {
            if (l != null) {
                try {
                    l.unlock();
                } catch (Throwable _) {
                }
            }
        }
    }

    protected static class LockStruct {
        LockStruct(@NonNull ReentrantReadWriteLock lock) {
            this.readWriteLock = lock;
        }

        @Getter
        @JsonField(ignore = true)
        private ReentrantReadWriteLock readWriteLock;
        /**
         * 最后一次加锁/解锁时间：volatile保证清理线程能读到其他线程写入的最新值，避免按过期时间误删
         */
        @Getter
        @Setter
        private volatile LocalDateTime time = LocalDateTime.now();
        @Getter
        @Setter
        @JsonField(ignore = true)
        private Thread thread = Thread.currentThread();
        @Getter
        @Setter
        private Long userId;
        @Getter
        @Setter
        private String taskName;
        /**
         * 借用计数：业务线程从map取到锁对象时+1，执行完解锁后-1。
         * 只有计数为0才允许回收，从而避免“旧锁对象仍被某线程使用、
         * 而同一key又被新建一把新锁”导致互斥失效
         */
        @JsonField(ignore = true)
        private final AtomicInteger refs = new AtomicInteger();

        /**
         * 借用锁对象（只允许在map的compute内调用，与清理的computeIfPresent在同一key上原子互斥）
         */
        private void retain() {
            refs.incrementAndGet();
        }

        /**
         * 归还锁对象（解锁后调用）
         */
        private void release() {
            refs.updateAndGet(v -> v > 0 ? v - 1 : 0);
        }

        /**
         * 是否已可回收：无人借用、锁未被持有且无等待者、并且超过cutoff未被使用
         *
         * @param cutoff 过期时间线
         */
        private boolean isExpired(@NonNull LocalDateTime cutoff) {
            if (refs.get() > 0) {
                return false;
            }
            //引用计数已保证无人在用，锁状态与等待队列作为兼顾未来改动的兜底校验
            if (readWriteLock != null && (readWriteLock.isWriteLocked() || readWriteLock.getReadLockCount() > 0
                    || readWriteLock.hasQueuedThreads())) {
                return false;
            }
            return time.isBefore(cutoff);
        }
    }
}
