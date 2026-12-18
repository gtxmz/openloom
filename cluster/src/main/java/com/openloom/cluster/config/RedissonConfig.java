package com.openloom.cluster.config;

import cn.hutool.core.thread.ThreadFactoryBuilder;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Destroy;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 集群模式 Redis 客户端：支持 single / sentinel / cluster 三种部署，供缓存、锁、事件总线、
 * 限流与选主共用同一连接池；不配置 {@code cache.redis.server} 时直接启动失败。
 * <p>Netty 事件循环与 Redisson 内部回调使用专用的有界平台线程池，不借用业务虚拟线程池：
 * EventLoop 要求每个事件循环固定在一条常驻线程上，且避免业务高峰挤占 Redis 回调。</p>
 */
@XSlf4j
@Configuration
public class RedissonConfig {
    /**
     * 内部回调队列容量
     */
    private static final int WORKER_QUEUE_CAPACITY = 4096;
    private RedissonClient client;
    /**
     * Netty IO 线程池：每个 EventLoop 常驻占用一条平台线程，大小与 nettyThreads 对齐
     */
    private ThreadPoolExecutor nettyPool;
    /**
     * Redisson 内部任务回调线程池（队列满时降级为调用线程执行，不丢回调）
     */
    private ThreadPoolExecutor workerPool;

    @Bean
    public RedissonClient redissonClient() {
        client = Redisson.create(buildConfig());
        return client;
    }

    @Destroy
    public void close() {
        var current = client;
        if (current != null && !current.isShutdown()) {
            current.shutdown();
            log.info("Redisson客户端已关闭");
        }
        if (nettyPool != null) {
            nettyPool.shutdownNow();
        }
        if (workerPool != null) {
            workerPool.shutdownNow();
        }
    }

    private Config buildConfig() {
        var servers = Solon.cfg().get("cache.redis.server");
        if (StringUtils.isEmpty(servers)) {
            // 集群模式没有降级为本地实现的可能，必须在启动期明确失败
            throw new IllegalStateException("集群模式必须配置 cache.redis.server");
        }
        var addresses = parseAddresses(servers);
        var password = Solon.cfg().get("cache.redis.password");
        var db = Solon.cfg().getInt("cache.redis.db", 0);
        var mode = Solon.cfg().get(ConfigKey.REDIS_MODE, "single").trim().toLowerCase(Locale.ROOT);
        var config = new Config();
        //统一在 Config 层设置密码，避免各服务类型 setPassword 的弃用警告；服务端配置未单独设置时会回退使用该密码
        if (StringUtils.isNotEmpty(password)) {
            config.setPassword(password);
        }
        switch (mode) {
            case "cluster" -> config.useClusterServers().addNodeAddress(addresses);
            case "sentinel" -> {
                var masterName = Solon.cfg().get("cache.redis.master-name");
                AssertUtils.notEmpty(masterName, "哨兵模式必须配置 cache.redis.master-name");
                config.useSentinelServers()
                        .setMasterName(masterName)
                        .addSentinelAddress(addresses)
                        .setDatabase(db);
            }
            default -> config.useSingleServer().setAddress(addresses[0]).setDatabase(db);
        }
        int ioThreads = resolveThreads(ConfigKey.REDIS_IO_THREADS, 2, 4, 32);
        int workerThreads = resolveThreads(ConfigKey.REDIS_WORKER_THREADS, 4, 8, 64);
        nettyPool = new ThreadPoolExecutor(ioThreads, ioThreads, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(), ThreadFactoryBuilder.create().setNamePrefix("redisson-netty-").build());
        workerPool = new ThreadPoolExecutor(workerThreads, workerThreads, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(WORKER_QUEUE_CAPACITY),
                ThreadFactoryBuilder.create().setNamePrefix("redisson-worker-").build(),
                new ThreadPoolExecutor.CallerRunsPolicy());
        config.setNettyThreads(ioThreads);
        config.setNettyExecutor(nettyPool);
        config.setExecutor(workerPool);
        log.info("Redis模式：{}，地址：{}，IO线程：{}，回调线程：{}",
                mode, String.join(",", addresses), ioThreads, workerThreads);
        return config;
    }

    /**
     * 线程数优先取配置；未配置时按 CPU 核数换算并夹在上下限内
     */
    private static int resolveThreads(String key, int perCpu, int min, int max) {
        var configured = Solon.cfg().getInt(key, 0);
        if (configured > 0) {
            return configured;
        }
        return Math.max(min, Math.min(max, Runtime.getRuntime().availableProcessors() * perCpu));
    }

    private static String[] parseAddresses(String servers) {
        return Arrays.stream(servers.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .map(item -> item.startsWith("redis://") || item.startsWith("rediss://") ? item : "redis://" + item)
                .toArray(String[]::new);
    }
}
