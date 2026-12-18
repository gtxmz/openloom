package com.openloom.core.kernel.plugin;

/**
 * 插件加载作用域：插件在 {@code start()} 期间注册扩展点时，用于标识当前插件ID。
 * <p>由插件运行时在启动插件前后成对 {@link #enter(String)} / {@link #exit()}，
 * 注册表读取 {@link #requireCurrent()} 作为扩展点的归属 owner，保证管理器能按插件自动注销。</p>
 */
public final class PluginLoadScope {
    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private PluginLoadScope() {
    }

    /**
     * 进入插件加载作用域
     *
     * @param pluginId 当前正在加载的插件ID
     */
    public static void enter(String pluginId) {
        CURRENT.set(pluginId);
    }

    /**
     * 退出插件加载作用域
     */
    public static void exit() {
        CURRENT.remove();
    }

    /**
     * 当前插件ID
     *
     * @return 不在插件加载作用域内返回 null
     */
    public static String current() {
        return CURRENT.get();
    }

    /**
     * 获取当前插件ID，不在插件加载作用域内直接拒绝
     *
     * @return 当前插件ID
     * @throws IllegalStateException 不在插件 start() 期间
     */
    public static String requireCurrent() {
        String owner = CURRENT.get();
        if (owner == null) {
            throw new IllegalStateException("插件扩展点必须在插件 start() 期间注册");
        }
        return owner;
    }
}
