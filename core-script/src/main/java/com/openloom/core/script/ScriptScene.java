package com.openloom.core.script;

import com.openloom.common.constant.ConfigKey;
import lombok.Getter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 脚本执行场景：登记各场景的超时配置键与内置默认超时。
 * <p>
 * 超时读取链路与平台配置体系一致：数据库配置值 → yml 配置值（app.yml 的 open-loom.script 节）→
 * 全局兜底键 {@link ConfigKey#SCRIPT_TIMEOUT} → 场景内置默认值，依次兜底；
 * 任一环节读到非法值（非正数）视为未配置，继续向下一级兜底。
 * 解析结果带进程内短缓存（见 {@link #getTimeoutMs()}），避免每次脚本执行都穿透配置服务。
 */
@Getter
public enum ScriptScene {
    /**
     * 业务脚本：工作流节点事件脚本、保存前/后执行脚本等
     */
    BIZ(ConfigKey.SCRIPT_TIMEOUT_BIZ, 10_000L),
    /**
     * API连接器：请求前置脚本与响应结果分析脚本
     */
    API_CONNECTOR(ConfigKey.SCRIPT_TIMEOUT_API, 3_000L),
    /**
     * 动态API脚本
     */
    DYNAMIC_API(ConfigKey.SCRIPT_TIMEOUT_DY_API, 3_000L),
    /**
     * 查询脚本：列表/按标识/选择器/聚合取数
     */
    QUERY(ConfigKey.SCRIPT_TIMEOUT_QUERY, 3_000L),
    /**
     * 数据处理流脚本节点：全量处理上游数据
     */
    DATAFLOW(ConfigKey.SCRIPT_TIMEOUT_DATAFLOW, 30_000L),
    /**
     * 定时任务脚本
     */
    TASK(ConfigKey.SCRIPT_TIMEOUT_TASK, 300_000L),
    /**
     * 配置项校验脚本
     */
    CONFIG_VALIDATE(ConfigKey.SCRIPT_TIMEOUT_CONFIG, 3_000L);

    /**
     * 超时值进程内缓存的键=场景名，避免每次脚本执行都穿透配置服务（数据库查询与告警日志）
     */
    private static final Map<String, TimeoutEntry> TIMEOUT_CACHE = new ConcurrentHashMap<>();

    /**
     * 超时值缓存有效期（毫秒）：配置修改后最多延迟该时长生效
     */
    private static final long CACHE_TTL_MS = 30_000L;

    /**
     * 场景级超时配置键
     */
    private final String configKey;
    /**
     * 场景内置默认超时（毫秒）
     */
    private final long defaultTimeoutMs;

    ScriptScene(String configKey, long defaultTimeoutMs) {
        this.configKey = configKey;
        this.defaultTimeoutMs = defaultTimeoutMs;
    }

    /**
     * 超时缓存条目
     *
     * @param timeoutMs 超时毫秒值
     * @param expireAt  缓存过期时刻（epoch 毫秒）
     */
    private record TimeoutEntry(long timeoutMs, long expireAt) {
    }

    /**
     * 获取本场景的超时值（毫秒）；结果带进程内短缓存（有效期 {@value #CACHE_TTL_MS} 毫秒），
     * 配置修改后最多延迟该时长生效
     *
     * @return 场景级配置值 → 全局兜底配置值 → 场景内置默认值，依次兜底
     */
    public long getTimeoutMs() {
        var cached = TIMEOUT_CACHE.get(name());
        if (cached != null && cached.expireAt() > System.currentTimeMillis()) {
            return cached.timeoutMs();
        }
        long timeoutMs = resolveTimeoutMs();
        TIMEOUT_CACHE.put(name(), new TimeoutEntry(timeoutMs, System.currentTimeMillis() + CACHE_TTL_MS));
        return timeoutMs;
    }

    /**
     * 解析本场景的超时值（毫秒）：场景级配置值 → 全局兜底配置值 → 内置默认值
     *
     * @return 解析出的超时毫秒值
     */
    private long resolveTimeoutMs() {
        Long sceneValue = getConfigLong(configKey);
        if (sceneValue != null) {
            return sceneValue;
        }
        Long globalValue = getConfigLong(ConfigKey.SCRIPT_TIMEOUT);
        return globalValue != null ? globalValue : defaultTimeoutMs;
    }

    /**
     * 读取配置值为正的毫秒数
     *
     * @param key 配置键
     * @return 合法毫秒值；未配置、读取失败或非正数时返回null
     */
    private static Long getConfigLong(String key) {
        try {
            ScriptConfigProvider configService = ScriptConfigProviders.get();
            if (configService == null) {
                return null;
            }
            Long value = configService.getLong(key);
            return value != null && value > 0 ? value : null;
        } catch (Exception e) {
            //非容器环境（如单元测试）下无配置服务，按未配置处理
            return null;
        }
    }
}
