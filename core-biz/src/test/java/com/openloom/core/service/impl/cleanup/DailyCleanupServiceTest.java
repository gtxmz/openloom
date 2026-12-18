package com.openloom.core.service.impl.cleanup;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.delete.ExpressionDeletable;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.easy.query.core.proxy.columns.types.SQLLocalDateTimeTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLLongTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLStringTypeColumn;
import com.openloom.common.constant.ConfigKey;
import com.openloom.core.domain.cluster.SysJobFireEntity;
import com.openloom.core.domain.cluster.proxy.SysJobFireEntityProxy;
import com.openloom.core.service.config.IConfigService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 定时任务触发记录清理（M4）行为级验证：仅按 fireTime 删除终态旧行且分页批删，
 * 配置为 0/null/负数时不执行清理。
 */
class DailyCleanupServiceTest {

    private record Call(String prop, String method, Object[] args) {
    }

    @Test
    @SuppressWarnings("unchecked")
    void cleanupDeletesTerminalRowsBeforeCutoffInBatches() throws Exception {
        var batches = new ArrayList<List<Long>>();
        var first = new ArrayList<Long>();
        for (long i = 1; i <= 1000; i++) {
            first.add(i);
        }
        batches.add(first);
        batches.add(List.of(1001L, 1002L));
        var queryIndex = new AtomicInteger();
        var queryCalls = new AtomicInteger();
        var queryConditions = new ArrayList<Call>();
        var deleteCalls = new AtomicInteger();
        var deleteConditions = new ArrayList<Call>();
        var deletedBatches = new ArrayList<List<Long>>();

        var chainProxyClass = Class.forName(proxyClassName(SysJobFireEntity.class));
        var query = Proxy.newProxyInstance(DailyCleanupServiceTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class}, (p, method, args) -> switch (method.getName()) {
                    case "where" -> {
                        applySqlAction(args[args.length - 1], fakeProxy(chainProxyClass, "", queryConditions));
                        yield p;
                    }
                    case "orderBy" -> {
                        applySqlAction(args[args.length - 1], fakeProxy(chainProxyClass, "", queryConditions));
                        yield p;
                    }
                    case "limit", "select", "configure" -> p;
                    case "toList" -> batches.get(queryIndex.getAndIncrement());
                    default -> defaultValue(method);
                });
        var deletable = Proxy.newProxyInstance(DailyCleanupServiceTest.class.getClassLoader(),
                new Class<?>[]{ExpressionDeletable.class}, (p, method, args) -> switch (method.getName()) {
                    case "where" -> {
                        applySqlAction(args[args.length - 1], fakeProxy(chainProxyClass, "", deleteConditions));
                        yield p;
                    }
                    case "executeRows" -> {
                        deleteCalls.incrementAndGet();
                        var batch = deleteConditions.stream()
                                .filter(c -> "id".equals(c.prop()) && "in".equals(c.method()))
                                .reduce((a, b) -> b)
                                .map(c -> (List<Long>) c.args()[0])
                                .orElse(List.of());
                        deletedBatches.add(batch);
                        yield (long) batch.size();
                    }
                    default -> defaultValue(method);
                });
        var db = (EasyEntityQuery) Proxy.newProxyInstance(DailyCleanupServiceTest.class.getClassLoader(),
                new Class<?>[]{EasyEntityQuery.class}, (p, method, args) -> switch (method.getName()) {
                    case "queryable" -> {
                        queryCalls.incrementAndGet();
                        yield query;
                    }
                    case "deletable" -> deletable;
                    default -> defaultValue(method);
                });

        var days = 30;
        long total = DailyCleanupService.cleanupJobFire(db, days);

        assertEquals(2, queryCalls.get(), "首批满 1000 条应继续查询第二批");
        assertEquals(2, deleteCalls.get());
        assertEquals(1002L, total);
        assertEquals(2, deletedBatches.size());
        assertEquals(1000, deletedBatches.get(0).size());
        assertEquals(List.of(1001L, 1002L), deletedBatches.get(1));

        assertTrue(queryConditions.stream().anyMatch(c -> "status".equals(c.prop()) && "in".equals(c.method())
                && Objects.equals(List.of("SUCCESS", "FAILED", "SKIPPED", "MISSED"), c.args()[0])),
                "查询条件必须仅包含终态状态");
        var cutoff = LocalDate.now().minusDays(days).atStartOfDay();
        assertTrue(queryConditions.stream().anyMatch(c -> "fireTime".equals(c.prop()) && "lt".equals(c.method())
                && Objects.equals(cutoff, c.args()[0])), "查询条件必须按 fireTime 截止时间过滤");
        assertTrue(queryConditions.stream().anyMatch(c -> "id".equals(c.prop()) && "asc".equals(c.method())));
    }

    @Test
    void cleanupReturnsZeroWhenNoRows() throws Exception {
        var chainProxyClass = Class.forName(proxyClassName(SysJobFireEntity.class));
        var conditions = new ArrayList<Call>();
        var deleteCalls = new AtomicInteger();
        var query = Proxy.newProxyInstance(DailyCleanupServiceTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class}, (p, method, args) -> switch (method.getName()) {
                    case "where" -> {
                        applySqlAction(args[args.length - 1], fakeProxy(chainProxyClass, "", conditions));
                        yield p;
                    }
                    case "orderBy", "limit", "select", "configure" -> p;
                    case "toList" -> List.of();
                    default -> defaultValue(method);
                });
        var db = (EasyEntityQuery) Proxy.newProxyInstance(DailyCleanupServiceTest.class.getClassLoader(),
                new Class<?>[]{EasyEntityQuery.class}, (p, method, args) -> {
                    if ("queryable".equals(method.getName())) {
                        return query;
                    }
                    if ("deletable".equals(method.getName())) {
                        deleteCalls.incrementAndGet();
                        return null;
                    }
                    return defaultValue(method);
                });

        assertEquals(0L, DailyCleanupService.cleanupJobFire(db, 30));
        assertEquals(0, deleteCalls.get(), "无过期行不得执行删除");
    }

    @Test
    void configZeroSkipsCleanupWithoutTouchingDatabase() throws Exception {
        var service = new DailyCleanupService();
        var key = new AtomicReference<String>();
        setField(service, "configService", (IConfigService) Proxy.newProxyInstance(
                DailyCleanupServiceTest.class.getClassLoader(), new Class<?>[]{IConfigService.class},
                (p, method, args) -> {
                    if ("getInteger".equals(method.getName())) {
                        key.set((String) args[0]);
                        return 0;
                    }
                    return defaultValue(method);
                }));
        Method cleanup = DailyCleanupService.class.getDeclaredMethod("cleanupJobFire");
        cleanup.setAccessible(true);

        cleanup.invoke(service);

        assertEquals(ConfigKey.JOB_FIRE_RETAIN_DAYS, key.get());
    }

    private static String proxyClassName(Class<?> entityType) {
        return entityType.getPackageName() + ".proxy." + entityType.getSimpleName() + "Proxy";
    }

    private static Object fakeProxy(Class<?> type, String prop, List<Call> calls) {
        if (!type.isInterface()) {
            if (type == SysJobFireEntityProxy.class) {
                return new FakeSysJobFireEntityProxy(calls);
            }
            throw new IllegalStateException("无法代理非接口类型：" + type.getName());
        }
        return Proxy.newProxyInstance(DailyCleanupServiceTest.class.getClassLoader(), new Class<?>[]{type},
                (p, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "toString" -> "fake(" + (prop.isEmpty() ? type.getSimpleName() : prop) + ")";
                            case "hashCode" -> System.identityHashCode(p);
                            case "equals" -> p == args[0];
                            default -> null;
                        };
                    }
                    if (!prop.isEmpty()) {
                        calls.add(new Call(prop, method.getName(), args));
                    }
                    var rt = method.getReturnType();
                    if (prop.isEmpty()) {
                        if (method.getParameterCount() == 0 && rt.isInterface() && !rt.getName().startsWith("java.")) {
                            return fakeProxy(rt, method.getName(), calls);
                        }
                        return defaultValue(method);
                    }
                    if (rt.isInterface() && !rt.getName().startsWith("java.")) {
                        return fakeProxy(rt, prop + "." + method.getName(), calls);
                    }
                    return defaultValue(method);
                });
    }

    private static final class FakeSysJobFireEntityProxy extends SysJobFireEntityProxy {
        private final List<Call> calls;

        FakeSysJobFireEntityProxy(List<Call> calls) {
            this.calls = calls;
        }

        @SuppressWarnings("unchecked")
        private <T> T column(Class<?> columnType, String prop) {
            return (T) Proxy.newProxyInstance(DailyCleanupServiceTest.class.getClassLoader(), new Class<?>[]{columnType},
                    (p, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "toString" -> "fake(" + prop + ")";
                                case "hashCode" -> System.identityHashCode(p);
                                case "equals" -> p == args[0];
                                default -> null;
                            };
                        }
                        calls.add(new Call(prop, method.getName(), args));
                        return defaultValue(method);
                    });
        }

        @Override
        public SQLStringTypeColumn<SysJobFireEntityProxy> status() {
            return column(SQLStringTypeColumn.class, "status");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysJobFireEntityProxy> fireTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "fireTime");
        }

        @Override
        public SQLLongTypeColumn<SysJobFireEntityProxy> id() {
            return column(SQLLongTypeColumn.class, "id");
        }
    }

    private static void applySqlAction(Object action, Object fake) throws Exception {
        if (action == null) {
            return;
        }
        for (var name : List.of("accept", "apply")) {
            for (var method : action.getClass().getMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == 1) {
                    method.invoke(action, fake);
                    return;
                }
            }
        }
        throw new IllegalStateException("无法识别的SQL动作类型：" + action.getClass());
    }

    private static Object defaultValue(Method method) {
        var rt = method.getReturnType();
        if (!rt.isPrimitive()) {
            return null;
        }
        if (rt == boolean.class) {
            return false;
        }
        if (rt == int.class) {
            return 0;
        }
        if (rt == long.class) {
            return 0L;
        }
        if (rt == double.class) {
            return 0d;
        }
        if (rt == float.class) {
            return 0f;
        }
        if (rt == short.class) {
            return (short) 0;
        }
        if (rt == byte.class) {
            return (byte) 0;
        }
        if (rt == char.class) {
            return '\0';
        }
        return null;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        for (Class<?> current = target.getClass(); current != null; current = current.getSuperclass()) {
            try {
                var field = current.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                //向上层基类查找
            }
        }
        throw new NoSuchFieldException(name);
    }
}
