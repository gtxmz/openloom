package com.openloom.core.startup;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.LockTimeoutException;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.kernel.dynamicTable.TableSyncTableCollector;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.AppContext;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 启动表结构同步器：在 Solon {@code AppBeanLoadEndEvent}（bean 扫描完成、所有 {@code @Init} 执行之前）
 * 收集 {@link TableSyncProvider} 实现，统一执行「判存建表；已存在则比对索引并补列」。
 * <p>语义与改造前各 Service 的 {@code @Init} 循环一致：默认失败即启动失败；辅助表提供者可通过
 * {@link TableSyncProvider#fatalOnFailure()} 降级为仅记录错误。{@code open-loom.db.schema-sync-enabled=false}
 * 时整体跳过（默认 true）。</p>
 */
@XSlf4j
public final class TableSchemaSyncInitializer {

    /**
     * 主键补建执行器：补主键需要全表扫描建唯一索引，大表耗时长，放到后台单线程不阻塞启动
     */
    private static final ExecutorService PRIMARY_KEY_SYNC_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        var thread = new Thread(runnable, "schema-primary-key-sync");
        thread.setDaemon(true);
        return thread;
    });
    /**
     * 启动 DDL 串行化锁的等待时长（秒）：多实例同时启动时先到者建表，后到者等待后只做补列/补索引
     */
    private static final long SCHEMA_LOCK_WAIT_SECONDS = 120L;
    /**
     * 启动 DDL 串行化锁等待超时后的最大尝试次数：获锁超时说明其他节点正在执行 DDL，
     * 本节点只等待重试，绝不自行并发执行 DDL
     */
    private static final int SCHEMA_LOCK_MAX_ATTEMPTS = 3;

    private TableSchemaSyncInitializer() {
    }

    /**
     * 同步全部 provider 声明的实体表
     *
     * @param context 应用上下文（事件发生时 bean 已构造并完成注入）
     */
    public static void syncAll(AppContext context) {
        if (!context.cfg().getBool(ConfigKey.SCHEMA_SYNC_ENABLED, true)) {
            log.info("启动表结构同步已关闭（{}=false），跳过表结构同步", ConfigKey.SCHEMA_SYNC_ENABLED);
            return;
        }
        var tables = TableSyncTableCollector.collectEntries(context);
        boolean syncPrimaryKey = context.cfg().getBool(ConfigKey.PRIMARY_KEY_SYNC_ENABLED, true);
        var created = new AtomicInteger();
        var fatalError = new AtomicReference<Throwable>();
        //多实例串行化启动 DDL：同一时刻只让一个实例建表/补列，避免并发 DDL 争抢元数据锁互相失败；
        //后到节点获锁超时只等待重试（由先到节点完成同步），不再降级为自行执行 DDL
        var executed = new AtomicBoolean(false);
        var lockService = context.getBean(ILockService.class);
        if (lockService == null) {
            executed.set(true);
            runSync(tables, syncPrimaryKey, created, fatalError);
        } else {
            for (int attempt = 1; attempt <= SCHEMA_LOCK_MAX_ATTEMPTS && !executed.get(); attempt++) {
                try {
                    lockService.tryLock(LockKey.SCHEMA_SYNC_STARTUP, "启动表结构同步", SCHEMA_LOCK_WAIT_SECONDS,
                            TimeUnit.SECONDS, () -> {
                                executed.set(true);
                                runSync(tables, syncPrimaryKey, created, fatalError);
                            });
                } catch (Throwable e) {
                    if (executed.get()) {
                        //已进入锁内执行：锁内抛出的异常直接向上传递，不再降级重跑
                        throw e instanceof RuntimeException runtime ? runtime
                                : new IllegalStateException("启动表结构同步失败", e);
                    }
                    if (LockTimeoutException.isCausedBy(e)) {
                        log.warn("等待启动表结构同步锁超时（第{}/{}次），其他节点可能正在同步表结构",
                                attempt, SCHEMA_LOCK_MAX_ATTEMPTS);
                        continue;
                    }
                    //锁服务不可用（无Redis/锁上下文缺失）：无法跨节点互斥，降级为本地幂等同步，避免启动失败
                    log.warn("启动表结构同步锁不可用，降级为本地幂等同步：{}", e.getMessage());
                    executed.set(true);
                    runSync(tables, syncPrimaryKey, created, fatalError);
                    break;
                }
            }
            if (!executed.get()) {
                throw new IllegalStateException("等待启动表结构同步锁超时：其他节点仍在执行表结构同步，已中止启动以避免并发DDL");
            }
        }
        if (fatalError.get() != null) {
            throw new IllegalStateException(fatalError.get().getMessage(), fatalError.get().getCause());
        }
        log.info("启动表结构同步完成：表={}，新建={}", tables.size(), created.get());
    }

    /**
     * 逐表同步：判存建表并发执行（不同表 DDL 可并行），已存在则补索引/补列；建表失败时回查存在性，
     * 表已存在（并发/多实例建表）视为成功，避免后到实例把"表已存在"当致命错误中断启动
     *
     * @param tables         待同步实体表
     * @param syncPrimaryKey 是否补主键
     * @param created        新建表计数
     * @param fatalError     致命错误收集器（首个致命错误）
     */
    private static void runSync(Map<String, TableSyncTableCollector.TableEntry> tables, boolean syncPrimaryKey,
                                AtomicInteger created, AtomicReference<Throwable> fatalError) {

        var start = System.currentTimeMillis();
        try (var executor = Executors.newFixedThreadPool(Math.clamp(tables.size(), 1, 4))) {
            for (var entry : tables.values()) {
                executor.execute(() -> {
                    try {
                        if (!DynamicTableFacade.exists(entry.entity())) {
                            try {
                                DynamicTableFacade.createTable(entry.entity());
                                created.incrementAndGet();
                                return;//新建表的索引随建表语句一并创建，无需再补
                            } catch (Throwable createError) {
                                if (!DynamicTableFacade.exists(entry.entity())) {
                                    throw createError;
                                }
                                log.warn("表[{}]建表失败但表已存在（并发/多实例建表），按幂等成功继续补索引/补列",
                                        entry.entity().getName(), createError);
                            }
                        }
                        DynamicTableFacade.syncIndexes(entry.entity());
                        DynamicTableFacade.syncColumns(entry.entity());
                        if (syncPrimaryKey) {
                            PRIMARY_KEY_SYNC_EXECUTOR.execute(() -> {
                                try {
                                    DynamicTableFacade.syncPrimaryKey(entry.entity());
                                } catch (Throwable e) {
                                    log.warn("主键同步失败（不阻断启动）: {}", entry.entity().getName(), e);
                                }
                            });
                        }
                    } catch (Throwable e) {
                        if (entry.fatal()) {
                            fatalError.compareAndSet(null,
                                    new IllegalStateException("表结构同步失败: " + entry.entity().getName(), e));
                        } else {
                            log.error("表结构同步失败（辅助表，仅记录不阻断启动）: {}", entry.entity().getName(), e);
                        }
                    }
                });
            }
        }
        log.info("启动表结构同步耗时={}ms", System.currentTimeMillis() - start);
    }

    /**
     * 收集全部 provider 声明的实体表清单（启动同步与表结构差异扫描共用，保证两个入口口径一致）
     *
     * @param context 应用上下文
     * @return 实体全名 → 实体类，按实体全名排序
     */
    public static Map<String, Class<?>> collectSyncTables(AppContext context) {
        return TableSyncTableCollector.collectSyncTables(context);
    }
}
