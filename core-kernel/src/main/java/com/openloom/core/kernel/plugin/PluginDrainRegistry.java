package com.openloom.core.kernel.plugin;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 插件在途执行计数：节点处理器执行期间 {@link #enter(String)} / {@link #exit(String)} 成对计数，
 * 插件停用前等待归零（排空），超时由调用方强制继续并告警。
 * <p>静态实现，供流程引擎、数据流引擎与插件管理共用，不依赖容器。</p>
 */
public final class PluginDrainRegistry {
    /**
     * 进程内全部进程共用一个轮询间隔（毫秒）
     */
    private static final long POLL_MILLIS = 50;
    /**
     * 插件ID → 在途数
     */
    private static final Map<String, AtomicInteger> IN_FLIGHT = new ConcurrentHashMap<>();

    private PluginDrainRegistry() {
    }

    /**
     * 进入在途：处理器开始执行前调用
     *
     * @param pluginId 插件ID（为空忽略）
     */
    public static void enter(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            return;
        }
        IN_FLIGHT.computeIfAbsent(pluginId, key -> new AtomicInteger()).incrementAndGet();
    }

    /**
     * 退出在途：处理器执行结束后调用（必须与 {@link #enter(String)} 成对）
     *
     * @param pluginId 插件ID（为空忽略）
     */
    public static void exit(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            return;
        }
        AtomicInteger counter = IN_FLIGHT.get(pluginId);
        if (counter == null) {
            return;
        }
        if (counter.decrementAndGet() <= 0) {
            IN_FLIGHT.remove(pluginId, counter);
        }
    }

    /**
     * 当前在途数
     *
     * @param pluginId 插件ID
     * @return 在途数
     */
    public static int inFlight(String pluginId) {
        AtomicInteger counter = IN_FLIGHT.get(pluginId);
        return counter == null ? 0 : Math.max(counter.get(), 0);
    }

    /**
     * 等待在途归零
     *
     * @param pluginId 插件ID
     * @param timeout  等待上限
     * @return 已归零返回 true；超时返回 false（调用方可强制继续）
     */
    public static boolean awaitDrained(String pluginId, Duration timeout) {
        long deadline = System.nanoTime() + Math.max(timeout.toNanos(), 0);
        while (inFlight(pluginId) > 0) {
            if (System.nanoTime() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }
}
