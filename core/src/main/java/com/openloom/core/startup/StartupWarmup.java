package com.openloom.core.startup;

import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.service.impl.ai.AiVectorIndexService;
import com.openloom.core.utils.DbUtils;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;

import javax.sql.DataSource;

/**
 * 启动预热：把与启动关键路径无依赖的首次初始化（远程数据源物理连接、jvector 静态初始化）
 * 交给项目虚拟线程池后台执行，与建表同步/@Init 等阶段重叠；预热失败仅告警，不阻断启动。
 */
@XSlf4j
public final class StartupWarmup {
    /**
     * 日志库数据源名称
     */
    private static final String LOG_DATA_SOURCE = "log";
    /**
     * 连接泄漏检测阈值配置键（毫秒）：配置未显式开启泄漏检测时按该值补充
     */
    private static final String LEAK_DETECTION_KEY = "open-loom.db.leak-detection-ms";
    /**
     * 连接泄漏检测默认阈值：5 分钟，需大于最长合法占用（流式导出/游标遍历）避免误报
     */
    private static final long LEAK_DETECTION_MS = 300_000L;

    private StartupWarmup() {
    }

    /**
     * 并行预热默认数据源与日志库数据源的物理连接，须在数据源 Bean 注册完成后调用
     */
    public static void warmDataSources() {
        ThreadUtils.run(() -> warmDataSource(null));
        ThreadUtils.run(() -> warmDataSource(LOG_DATA_SOURCE));
    }

    /**
     * 应用启动完成后触发 jvector 后台预热（提前完成向量类型支持的静态初始化）
     */
    public static void afterStarted() {
        ThreadUtils.run(AiVectorIndexService::prewarmVectorSupport);
    }

    /**
     * 物理建立数据源首连接并执行连通性检测
     *
     * @param dataSourceName 数据源名称，为空表示默认数据源
     */
    private static void warmDataSource(String dataSourceName) {
        var displayName = dataSourceName == null ? "默认数据源" : "数据源[" + dataSourceName + "]";
        try {
            DataSource dataSource = dataSourceName == null ? DbUtils.getDataSource() : DbUtils.getDataSource(dataSourceName);
            if (dataSource == null) {
                return;
            }
            tunePool(dataSource, displayName);
            try (var connection = dataSource.getConnection()) {
                //物理连接在 getConnection() 时已建立，取元数据即可验证连通性，且不依赖方言对无 from 的 select 的支持（Oracle/达梦必须有 from）
                connection.getMetaData().getDatabaseProductName();
            }
        } catch (Throwable e) {
            log.warn("{}预热失败（不阻断启动）：{}", displayName, e.getMessage());
        }
    }

    /**
     * 连接池兜底补强：配置未开启泄漏检测时按默认值补上（不改 yml，运行期 setter 对后续借用生效），
     * 让长时间未归还的连接能被暴露出来；同时把生效的连接超时打出来便于排障
     *
     * @param dataSource 数据源
     * @param displayName 展示名（日志定位用）
     */
    private static void tunePool(DataSource dataSource, String displayName) {

        if (!(dataSource instanceof HikariDataSource hikari)) {
            return;
        }
        long threshold = Solon.cfg().getLong(LEAK_DETECTION_KEY, LEAK_DETECTION_MS);
        if (hikari.getLeakDetectionThreshold() <= 0 && threshold > 0) {
            try {
                hikari.setLeakDetectionThreshold(threshold);
                log.info("{}未配置连接泄漏检测，已按默认值[{}ms]补充", displayName, threshold);
            } catch (Throwable e) {
                log.warn("{}补充连接泄漏检测失败：{}", displayName, e.getMessage());
            }
        }
        log.info("{}连接池参数：connectionTimeout={}ms，idleTimeout={}ms，leakDetectionThreshold={}ms",
                displayName, hikari.getConnectionTimeout(), hikari.getIdleTimeout(), hikari.getLeakDetectionThreshold());
    }
}
