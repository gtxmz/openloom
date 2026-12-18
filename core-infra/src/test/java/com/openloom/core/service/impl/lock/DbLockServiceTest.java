package com.openloom.core.service.impl.lock;

import com.easy.query.solon.integration.option.DatabaseEnum;
import com.openloom.common.exception.LockException;
import com.openloom.common.exception.LockTimeoutException;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.DbUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.noear.solon.SimpleSolonApp;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranIsolation;
import org.noear.solon.data.tran.TranPolicy;
import org.noear.solon.data.tran.TranUtils;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 数据库行锁 H2 集成测试：并发互斥/超时、回滚释放、重入、租户隔离、不支持的方言，
 * 以及各数据库方言 SQL 与锁超时异常识别单测
 */
public class DbLockServiceTest {
    private static SimpleSolonApp solonApp;
    private static final Transaction TRANSACTION_META = (Transaction) Proxy.newProxyInstance(
            DbLockServiceTest.class.getClassLoader(), new Class<?>[]{Transaction.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "policy" -> TranPolicy.required;
                case "isolation" -> TranIsolation.unspecified;
                case "readOnly" -> false;
                case "message" -> "";
                case "annotationType" -> Transaction.class;
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> "DbLockServiceTestTransaction";
                default -> throw new UnsupportedOperationException(method.getName());
            });

    private final DbLockService service = new DbLockService();

    @BeforeAll
    static void startSolon() throws Throwable {
        //@SolonTest(properties) 按 "=" 拆分属性值会丢失含 "=" 的 JDBC URL，故在 Solon 启动前直接写入系统属性
        System.setProperty("solon.dataSources.master!.class", "org.h2.jdbcx.JdbcDataSource");
        //属性按 H2 JdbcDataSource 字段名绑定（url/userName），Solon 4 按字段别名填充
        System.setProperty("solon.dataSources.master!.url", "jdbc:h2:mem:dblocktest;DB_CLOSE_DELAY=-1");
        System.setProperty("solon.dataSources.master!.userName", "sa");
        System.setProperty("easy-query.master.database", "h2");
        System.setProperty("easy-query.master.name-conversion", "underlined");
        System.setProperty("easy-query.master.delete-throw", "false");
        System.setProperty("easy-query.master.print-sql", "false");
        solonApp = new SimpleSolonApp(DbLockServiceTest.class, "-testing=1", "-scanning=0");
        solonApp.start(app -> {
            app.enableScanning(false);
            app.enableHttp(false);
        });
    }

    @AfterAll
    static void stopSolon() {
        if (solonApp != null) {
            solonApp.stop();
        }
    }

    @BeforeEach
    void ensureTable() throws Exception {
        try (Connection connection = DbUtils.getDataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS sys_db_lock ("
                    + "id BIGINT PRIMARY KEY, "
                    + "lock_key VARCHAR(255) NOT NULL, "
                    + "business_name VARCHAR(128), "
                    + "holder_user_id BIGINT, "
                    + "holder_task_name VARCHAR(255), "
                    + "node_id VARCHAR(64), "
                    + "locked_at TIMESTAMP, "
                    + "create_time TIMESTAMP, "
                    + "create_by BIGINT, "
                    + "create_ip VARCHAR(50), "
                    + "update_time TIMESTAMP, "
                    + "update_by BIGINT, "
                    + "update_ip VARCHAR(50), "
                    + "deleted BOOLEAN NOT NULL, "
                    + "CONSTRAINT uk_sys_db_lock_key UNIQUE (lock_key))");
        }
    }

    @Test
    void concurrentLockTimesOutAndAcquiresAfterCommit() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> holderError = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> {
                try {
                    lock("biz:concurrent", "测试业务", 3, () -> {
                        entered.countDown();
                        await(release);
                        return null;
                    });
                } catch (Throwable e) {
                    holderError.set(e);
                }
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS), "持锁线程应已进入临界区");
            LockTimeoutException timeout = assertThrows(LockTimeoutException.class,
                    () -> lock("biz:concurrent", "测试业务", 1, () -> "late"));
            assertEquals("数据[测试业务]被其他用户锁定，请稍后再试", timeout.getMessage());
            release.countDown();
            holder.get(5, TimeUnit.SECONDS);
            assertNull(holderError.get(), "持锁线程不应异常");
            assertEquals("ok", lock("biz:concurrent", "测试业务", 1, () -> "ok"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentFirstLockOnNewKeySerializesWithoutDeadlock() throws Exception {
        int threads = 4;
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            java.util.List<Future<String>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    try {
                        await(start);
                        return lock("biz:concurrent-first", "并发首次", 5, () -> "ok" + index);
                    } catch (Throwable e) {
                        error.compareAndSet(null, e);
                        throw e;
                    }
                }));
            }
            start.countDown();
            for (Future<String> future : futures) {
                assertTrue(future.get(15, TimeUnit.SECONDS).startsWith("ok"));
            }
            assertNull(error.get(), "并发首次加锁不应出现异常");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void businessExceptionRollsBackAndReleasesLock() throws Exception {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> lock("biz:rollback", "回滚业务", 1, () -> {
                    throw new IllegalStateException("boom");
                }));
        assertEquals("boom", error.getMessage());
        assertEquals("ok", lock("biz:rollback", "回滚业务", 1, () -> "ok"));
    }

    @Test
    void sameTransactionReentrantAndDifferentKeysDoNotBlock() throws Exception {
        assertEquals("inner", lock("biz:reenter", "重入业务", 1,
                () -> lock("biz:reenter", "重入业务", 1, () -> "inner")));

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> holderError = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(1);
        try {
            Future<?> holder = pool.submit(() -> {
                try {
                    lock("biz:key-a", "业务A", 3, () -> {
                        entered.countDown();
                        await(release);
                        return null;
                    });
                } catch (Throwable e) {
                    holderError.set(e);
                }
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertEquals("b", lock("biz:key-b", "业务B", 1, () -> "b"));
            release.countDown();
            holder.get(5, TimeUnit.SECONDS);
            assertNull(holderError.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void tenantScopedAndGlobalLockKeysIsolated() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> holderError = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> {
                AuthSupport.restoreContext(1L, null, null);
                try {
                    lock("biz:tenant", "租户业务", 3, () -> {
                        entered.countDown();
                        await(release);
                        return null;
                    });
                } catch (Throwable e) {
                    holderError.set(e);
                } finally {
                    AuthSupport.clear();
                }
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            //另一租户同名锁不互斥
            Future<String> otherTenant = pool.submit(() -> {
                AuthSupport.restoreContext(2L, null, null);
                try {
                    return lock("biz:tenant", "租户业务", 1, () -> "other-tenant");
                } finally {
                    AuthSupport.clear();
                }
            });
            assertEquals("other-tenant", otherTenant.get(5, TimeUnit.SECONDS));
            release.countDown();
            holder.get(5, TimeUnit.SECONDS);
            assertNull(holderError.get());

            CountDownLatch globalEntered = new CountDownLatch(1);
            CountDownLatch globalRelease = new CountDownLatch(1);
            Future<?> globalHolder = pool.submit(() -> {
                AuthSupport.restoreContext(1L, null, null);
                try {
                    lock("sys_global_biz", "全局业务", 3, () -> {
                        globalEntered.countDown();
                        await(globalRelease);
                        return null;
                    });
                } catch (Throwable e) {
                    holderError.set(e);
                } finally {
                    AuthSupport.clear();
                }
            });
            assertTrue(globalEntered.await(5, TimeUnit.SECONDS));
            Future<String> otherTenantGlobal = pool.submit(() -> {
                AuthSupport.restoreContext(2L, null, null);
                try {
                    return lock("sys_global_biz", "全局业务", 1, () -> "should-timeout");
                } finally {
                    AuthSupport.clear();
                }
            });
            Throwable globalError = null;
            try {
                otherTenantGlobal.get(5, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                globalError = e.getCause();
            }
            assertInstanceOf(LockTimeoutException.class, globalError);
            globalRelease.countDown();
            globalHolder.get(5, TimeUnit.SECONDS);
            assertNull(holderError.get());
        } finally {
            pool.shutdownNow();
            AuthSupport.clear();
        }
    }

    @Test
    void oversizedScopedKeyRejected() {
        LockException error = assertThrows(LockException.class,
                () -> lock("a".repeat(250), "超长key", 1, () -> "x"));
        assertTrue(error.getMessage().contains("key长度不能超过255"));
    }

    @Test
    void unsupportedDatabaseDialectRejected() {
        LockException error = assertThrows(LockException.class, () -> DbLockDialect.resolve(DatabaseEnum.SQLITE));
        assertTrue(error.getMessage().contains("不支持@DbLock数据库行锁"));
        LockException unknown = assertThrows(LockException.class, () -> DbLockDialect.resolve(DatabaseEnum.UNKNOWN));
        assertTrue(unknown.getMessage().contains("无法识别当前数据库类型"));
        assertInstanceOf(H2DbLockDialect.class, DbLockDialect.resolve(DatabaseEnum.H2));
    }

    @Test
    void dialectSqlAndTimeoutRecognition() {
        MysqlDbLockDialect mysql = new MysqlDbLockDialect();
        assertTrue(mysql.lockRowSql(3).contains("FOR UPDATE"));
        assertTrue(mysql.ensureRowSql().contains("ON DUPLICATE KEY UPDATE"));
        assertTrue(mysql.isLockTimeout(new SQLException("Lock wait timeout exceeded", "HY000", 1205)));
        assertFalse(mysql.isLockTimeout(new SQLException("other", "HY000", 1062)));

        H2DbLockDialect h2 = new H2DbLockDialect();
        assertTrue(h2.ensureRowSql().contains("MERGE INTO sys_db_lock"));
        assertTrue(h2.ensureRowSql().contains("KEY(lock_key)"));
        assertTrue(h2.isLockTimeout(new SQLException("Timeout trying to lock table", "HYT00", 50200)));
        assertFalse(h2.isLockTimeout(new SQLException("other", "23505", 23505)));

        PgDbLockDialect pg = new PgDbLockDialect();
        assertTrue(pg.ensureRowSql().contains("ON CONFLICT (lock_key) DO UPDATE"));
        assertTrue(pg.lockRowSql(2).contains("FOR UPDATE"));
        assertTrue(pg.isLockTimeout(new SQLException("canceling statement due to lock timeout", "57014", 0)));
        assertFalse(pg.isLockTimeout(new SQLException("other", "23505", 0)));

        OracleDbLockDialect oracle = new OracleDbLockDialect();
        assertTrue(oracle.lockRowSql(3).endsWith("FOR UPDATE WAIT 3"));
        assertTrue(oracle.lockRowSql(0).endsWith("FOR UPDATE"));
        assertTrue(oracle.ensureRowSql().contains("MERGE INTO sys_db_lock t USING"));
        assertTrue(oracle.isLockTimeout(new SQLException("ORA-30006: resource busy", "72000", 30006)));
        assertFalse(oracle.isLockTimeout(new SQLException("ORA-00001: unique constraint", "23000", 1)));

        SqlServerDbLockDialect sqlServer = new SqlServerDbLockDialect();
        assertTrue(sqlServer.lockRowSql(3).contains("UPDLOCK"));
        assertTrue(sqlServer.ensureRowSql().contains("WITH (HOLDLOCK)"));
        assertTrue(sqlServer.isLockTimeout(new SQLException("Lock request time out period exceeded.", "HYT00", 1222)));
        assertFalse(sqlServer.isLockTimeout(new SQLException("other", "23000", 2627)));

        SQLException root = new SQLException("wrapper reason", "HY000", 0);
        SQLException timeout = new SQLException("Lock wait timeout exceeded", "HY000", 1205);
        timeout.initCause(root);
        RuntimeException wrapped = new RuntimeException("outer", new RuntimeException("middle", timeout));
        assertTrue(DbLockDialect.resolve(DatabaseEnum.MYSQL).isLockTimeout(wrapped));

        assertTrue(MysqlDbLockDialect.HOLDER_QUERY_SQL.contains("holder_user_id"));
        assertEquals("数据[导入]被其他用户锁定，请稍后再试",
                LocalLockSupport.timeoutMessage("导入", null, null));
        assertEquals("数据[导入]被定时任务[定时同步]锁定，请稍后再试",
                LocalLockSupport.timeoutMessage("导入", null, "定时同步"));
        assertNull(h2.holderInfo(null, "k"));
    }

    private <T> T lock(String key, String name, int waitSeconds, Supplier<T> action) {
        try {
            Object[] holder = new Object[1];
            TranUtils.execute(TRANSACTION_META, () ->
                    holder[0] = service.execute(key, name, waitSeconds, action));
            @SuppressWarnings("unchecked")
            T result = (T) holder[0];
            return result;
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("等待超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
