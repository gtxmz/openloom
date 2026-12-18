package com.openloom.core.domain.configSync;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.NotAllowedException;
import org.noear.solon.Solon;

import java.util.function.Supplier;

/**
 * 正式区配置冻结守卫：部署配置 {@code open-loom.config.freeze=true} 时，拒绝一切对同步对象清单的本地写入。
 * <p>
 * 冻结与同步清单同源（都在 {@link SyncObjectKind} 里声明）：被冻结的配置只能由测试区同步写入，
 * 正式区因此成为只读镜像，避免两侧配置各改一半导致引用对不上。
 * <p>
 * 同步落库本身必须放行，由 {@link #runInSync} 在事务内建立线程级旁路；
 * 旁路只对当前线程有效，不会因为并发请求而失效。
 */
public final class ConfigFreezeGuard {
    /**
     * 冻结开关缓存（yml 静态配置，进程内只读一次）
     */
    private static volatile Boolean frozen;
    /**
     * 线程级旁路深度（同步落库期间放行冻结校验）
     */
    private static final ThreadLocal<Integer> SYNC_DEPTH = new ThreadLocal<>();

    private ConfigFreezeGuard() {
    }

    /**
     * 当前部署是否处于配置冻结状态
     *
     * @return 冻结返回 true
     */
    public static boolean isFrozen() {
        if (frozen == null) {
            frozen = Solon.cfg().getBool(ConfigKey.CONFIG_FREEZE, false);
        }
        return frozen;
    }

    /**
     * 校验实体写入是否被冻结拦截
     *
     * @param entityClass 本次写入的实体类型（原生 SQL 无法判定实体时传 null，不做冻结校验）
     * @throws NotAllowedException 正式区已冻结且该实体属于同步对象清单时抛出
     */
    public static void check(Class<?> entityClass) {
        if (!isFrozen() || (SYNC_DEPTH.get() != null && SYNC_DEPTH.get() > 0)) {
            return;
        }
        var kind = SyncObjectKind.of(entityClass);
        if (kind != null) {
            throw new NotAllowedException("正式区配置已冻结，" + kind.getLabel() + "只能由测试区同步写入");
        }
    }

    /**
     * 在同步落库上下文中执行（期间放行冻结校验，结束后恢复）
     *
     * @param runnable 同步落库逻辑
     */
    public static void runInSync(Runnable runnable) {
        enter();
        try {
            runnable.run();
        } finally {
            exit();
        }
    }

    /**
     * 在同步落库上下文中执行并返回结果（期间放行冻结校验，结束后恢复）
     *
     * @param supplier 同步落库逻辑
     * @param <T>      返回值类型
     * @return 执行结果
     */
    public static <T> T runInSync(Supplier<T> supplier) {
        enter();
        try {
            return supplier.get();
        } finally {
            exit();
        }
    }

    /**
     * 进入同步上下文
     */
    private static void enter() {
        var depth = SYNC_DEPTH.get();
        SYNC_DEPTH.set(depth == null ? 1 : depth + 1);
    }

    /**
     * 退出同步上下文（深度归零时清理线程变量，避免线程复用残留）
     */
    private static void exit() {
        var depth = SYNC_DEPTH.get();
        if (depth == null || depth <= 1) {
            SYNC_DEPTH.remove();
        } else {
            SYNC_DEPTH.set(depth - 1);
        }
    }
}
