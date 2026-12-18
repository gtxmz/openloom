package com.openloom.core.script;

/**
 * {@link ScriptConfigProvider} 的进程内注册点，由上层在启动时注入实现。
 */
public final class ScriptConfigProviders {

    private static volatile ScriptConfigProvider provider;

    private ScriptConfigProviders() {
    }

    /**
     * 获取已注册的配置端口
     *
     * @return 配置端口；尚未注册时返回 null
     */
    public static ScriptConfigProvider get() {
        return provider;
    }

    /**
     * 注册配置端口
     *
     * @param value 配置端口实现
     */
    public static void register(ScriptConfigProvider value) {
        provider = value;
    }

    /**
     * 注销配置端口
     */
    public static void unregister() {
        provider = null;
    }
}
