package com.openloom.core.script;

/**
 * 脚本内核读取系统配置的端口。
 * <p>实现由上层（core）在启动时注册到 {@link ScriptConfigProviders}，内核因此不依赖业务服务包；
 * 未注册时（如纯单元测试）各处按默认值处理。</p>
 */
public interface ScriptConfigProvider {
    /**
     * 读取布尔配置
     *
     * @param key 配置键
     * @return 配置值；未配置返回 null
     */
    Boolean getBoolean(String key);

    /**
     * 读取整型配置
     *
     * @param key 配置键
     * @return 配置值；未配置返回 null
     */
    Integer getInteger(String key);

    /**
     * 读取字符串配置
     *
     * @param key 配置键
     * @return 配置值；未配置返回 null
     */
    String getString(String key);

    /**
     * 读取长整型配置
     *
     * @param key 配置键
     * @return 配置值；未配置返回 null
     */
    Long getLong(String key);
}
