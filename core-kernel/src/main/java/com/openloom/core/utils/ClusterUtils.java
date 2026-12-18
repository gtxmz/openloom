package com.openloom.core.utils;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.StringUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 集群运行态工具类：只做纯计算与状态读取，主节点身份由装配模块在启动时注入。
 * <p>单机模式恒为主节点；集群模式下由 cluster 模块以 Redisson 租约选主结果驱动，
 * 因此 {@link #isMaster()} 可随故障转移实时变化，不再依赖静态配置的主节点IP。</p>
 */
@XSlf4j
public final class ClusterUtils {
    /**
     * 是否集群模式：进程生命周期内不变；无 Solon 容器（如单测）时按非集群处理且不缓存结果，避免容器启动前误判
     */
    private static volatile Boolean clusterMode;
    /**
     * 主节点判定器：单机默认恒真，集群由选主服务接管
     */
    private static volatile BooleanSupplier masterResolver = () -> true;
    /**
     * 当前节点ID解析器
     */
    private static volatile Supplier<String> nodeIdResolver = ClusterUtils::defaultNodeId;
    /**
     * 当前节点ID缓存：节点标识在进程生命周期内不变，解析一次后复用
     */
    private static volatile String cachedNodeId;
    /**
     * 当前 leader 任期号解析器（单机恒为 0）
     */
    private static volatile LongSupplier epochSupplier = () -> 0L;
    /**
     * 集群统一时钟解析器：单机默认本地时钟，集群由 RedisClusterClock 接管
     */
    private static volatile LongSupplier clockMillisSupplier = System::currentTimeMillis;

    private ClusterUtils() {
    }

    private static boolean resolveClusterMode() {
        var mode = clusterMode;
        if (mode != null) {
            return mode;
        }
        var cfg = Solon.cfg();
        if (cfg == null) {
            return false;
        }
        mode = cfg.getBool(ConfigKey.CLUSTER_ENABLED, false);
        clusterMode = mode;
        log.info("集群模式：{}", mode);
        return mode;
    }

    /**
     * 装配运行态判定器：由部署模块在启动时调用，替换默认实现
     *
     * @param masterResolver 主节点判定器
     * @param nodeIdResolver 节点ID解析器
     * @param epochSupplier  任期号解析器
     */
    public static void install(BooleanSupplier masterResolver, Supplier<String> nodeIdResolver, LongSupplier epochSupplier) {
        ClusterUtils.masterResolver = masterResolver == null ? () -> true : masterResolver;
        ClusterUtils.nodeIdResolver = nodeIdResolver == null ? ClusterUtils::defaultNodeId : nodeIdResolver;
        ClusterUtils.epochSupplier = epochSupplier == null ? () -> 0L : epochSupplier;
        ClusterUtils.cachedNodeId = null;
    }

    /**
     * 判断当前节点是否是主节点（集群模式下为实时 leader 身份）
     *
     * @return 是否是主节点
     */
    public static boolean isMaster() {
        return !isClusterMode() || masterResolver.getAsBoolean();
    }

    /**
     * 判断当前节点是否是集群模式
     *
     * @return 是否是集群模式
     */
    public static boolean isClusterMode() {
        return resolveClusterMode();
    }

    /**
     * 当前节点ID
     *
     * @return 节点ID
     */
    public static String getNodeId() {
        String id = cachedNodeId;
        if (id == null) {
            id = nodeIdResolver.get();
            if (id == null) {
                id = defaultNodeId();
            }
            cachedNodeId = id;
        }
        return id;
    }

    /**
     * 当前 leader 任期号（fencing epoch），单机模式为 0
     *
     * @return 任期号
     */
    public static long getEpoch() {
        return epochSupplier.getAsLong();
    }

    /**
     * 装配集群统一时钟解析器：集群模式由 Redis 校准后的时钟接管，传 null 恢复本地时钟
     *
     * @param clockMillisSupplier 毫秒时间解析器
     */
    public static void installClock(LongSupplier clockMillisSupplier) {
        ClusterUtils.clockMillisSupplier = clockMillisSupplier == null
                ? System::currentTimeMillis : clockMillisSupplier;
    }

    /**
     * 集群统一时钟（毫秒时间戳）：心跳、存活判定、定时任务 misfire 判定共用
     *
     * @return 毫秒时间戳
     */
    public static long nowMillis() {
        return clockMillisSupplier.getAsLong();
    }

    /**
     * 集群统一时钟（本地时区 LocalDateTime）
     *
     * @return 当前统一时间
     */
    public static LocalDateTime now() {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis()), ZoneId.systemDefault());
    }

    /**
     * 默认节点ID：优先取配置，其次按数据源 workerId 生成，最后退化为「本机IP:端口」。
     * <p>workerId 由启动期 @Init 异步先后分配，若节点注册早于分配，退化值在进程内保持不变，
     * 因此不会出现同一进程两个节点ID；集群部署仍建议显式配置 node-id。</p>
     *
     * @return 节点ID
     */
    private static String defaultNodeId() {
        var cfg = Solon.cfg();
        var configured = cfg == null ? null : cfg.get(ConfigKey.CLUSTER_NODE_ID);
        if (StringUtils.isNotEmpty(configured)) {
            return configured.trim();
        }
        try {
            return String.valueOf(IdUtils.getWorkerId());
        } catch (RuntimeException e) {
            // workerId 尚未分配时不能阻断启动期日志与断言，退化为主机稳定标识
            return localAddress() + ":" + (cfg == null ? 8080 : cfg.getInt("server.port", 8080));
        }
    }

    private static String localAddress() {
        var list = IpUtils.getLocal();
        if (list.isEmpty()) {
            return "127.0.0.1";
        }
        for (var ip : list) {
            if (!ip.startsWith("127.") && !"::1".equals(ip)) {
                return ip;
            }
        }
        return list.getFirst();
    }
}
