package com.openloom.cluster;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.easy.query.core.proxy.columns.types.SQLAnyTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLBooleanTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLIntegerTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLLocalDateTimeTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLLongTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLStringTypeColumn;
import com.openloom.core.domain.cluster.NodeRole;
import com.openloom.core.domain.cluster.NodeStatus;
import com.openloom.core.domain.cluster.proxy.SysJobFireEntityProxy;
import com.openloom.core.domain.cluster.proxy.SysNodeEntityProxy;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * 集群模块无容器单测桩基础：绕过构造器分配实例、反射注入字段、
 * 以及 EasyEntityQuery / easy-query 代理链的录制桩（记录 setColumns/where 中的字段赋值与条件）。
 */
public final class ClusterTestSupport {
    private static final Object UNSAFE;
    private static final Method ALLOCATE_INSTANCE;

    static {
        try {
            var unsafeType = Class.forName("sun.misc.Unsafe");
            var theUnsafe = unsafeType.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            UNSAFE = theUnsafe.get(null);
            ALLOCATE_INSTANCE = unsafeType.getMethod("allocateInstance", Class.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("无法初始化实例分配器", e);
        }
    }

    private ClusterTestSupport() {
    }

    @SuppressWarnings("unchecked")
    public static <T> T allocate(Class<T> type) {
        try {
            return type.cast(ALLOCATE_INSTANCE.invoke(UNSAFE, type));
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("无法绕过构造器分配实例：" + type.getName(), e);
        }
    }

    public static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(ClusterTestSupport.class.getClassLoader(), new Class<?>[]{type}, handler));
    }

    public static Object defaultValue(Method method) {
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

    public static void setField(Object target, String name, Object value) {
        try {
            var field = findField(target.getClass(), name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("注入字段失败：" + name, e);
        }
    }

    public static void setStaticField(Class<?> type, String name, Object value) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("注入静态字段失败：" + name, e);
        }
    }

    public static Object invoke(Object target, String methodName, Class<?>[] paramTypes, Object... args) {
        try {
            var method = target.getClass().getDeclaredMethod(methodName, paramTypes);
            method.setAccessible(true);
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException("调用失败：" + methodName, e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("调用失败：" + methodName, e);
        }
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                //向上层基类查找
            }
        }
        throw new NoSuchFieldException(name);
    }

    /**
     * 代理链字段调用记录：prop 为 lambda 中实体代理上的属性（status/error/nodeId 等），method 为该属性上的方法
     */
    public record Call(String prop, String method, Object[] args) {
    }

    public static Object fakeProxy(Class<?> type, String prop, List<Call> calls) {
        if (!type.isInterface()) {
            if (type == SysJobFireEntityProxy.class) {
                return new FakeSysJobFireEntityProxy(calls);
            }
            if (type == SysNodeEntityProxy.class) {
                return new FakeSysNodeEntityProxy(calls);
            }
            throw new IllegalStateException("无法代理非接口类型：" + type.getName());
        }
        return Proxy.newProxyInstance(ClusterTestSupport.class.getClassLoader(), new Class<?>[]{type}, (p, method, args) -> {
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

    /**
     * easy-query 实体代理是类而非接口，通过继承覆盖属性访问，返回记录调用的接口列代理
     */
    private static final class FakeSysJobFireEntityProxy extends SysJobFireEntityProxy {
        private final List<Call> calls;

        FakeSysJobFireEntityProxy(List<Call> calls) {
            this.calls = calls;
        }

        @SuppressWarnings("unchecked")
        private <T> T column(Class<?> columnType, String prop) {
            return (T) Proxy.newProxyInstance(ClusterTestSupport.class.getClassLoader(), new Class<?>[]{columnType},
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
        public SQLStringTypeColumn<SysJobFireEntityProxy> jobKey() {
            return column(SQLStringTypeColumn.class, "jobKey");
        }

        @Override
        public SQLLongTypeColumn<SysJobFireEntityProxy> taskId() {
            return column(SQLLongTypeColumn.class, "taskId");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysJobFireEntityProxy> fireTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "fireTime");
        }

        @Override
        public SQLStringTypeColumn<SysJobFireEntityProxy> nodeScope() {
            return column(SQLStringTypeColumn.class, "nodeScope");
        }

        @Override
        public SQLStringTypeColumn<SysJobFireEntityProxy> scheduleMode() {
            return column(SQLStringTypeColumn.class, "scheduleMode");
        }

        @Override
        public SQLStringTypeColumn<SysJobFireEntityProxy> triggerType() {
            return column(SQLStringTypeColumn.class, "triggerType");
        }

        @Override
        public SQLStringTypeColumn<SysJobFireEntityProxy> status() {
            return column(SQLStringTypeColumn.class, "status");
        }

        @Override
        public SQLStringTypeColumn<SysJobFireEntityProxy> nodeId() {
            return column(SQLStringTypeColumn.class, "nodeId");
        }

        @Override
        public SQLLongTypeColumn<SysJobFireEntityProxy> fencingEpoch() {
            return column(SQLLongTypeColumn.class, "fencingEpoch");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysJobFireEntityProxy> claimTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "claimTime");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysJobFireEntityProxy> lockExpireTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "lockExpireTime");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysJobFireEntityProxy> finishTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "finishTime");
        }

        @Override
        public SQLIntegerTypeColumn<SysJobFireEntityProxy> attempts() {
            return column(SQLIntegerTypeColumn.class, "attempts");
        }

        @Override
        public SQLIntegerTypeColumn<SysJobFireEntityProxy> maxAttempts() {
            return column(SQLIntegerTypeColumn.class, "maxAttempts");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysJobFireEntityProxy> nextRetryTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "nextRetryTime");
        }

        @Override
        public SQLStringTypeColumn<SysJobFireEntityProxy> error() {
            return column(SQLStringTypeColumn.class, "error");
        }

        @Override
        public SQLLongTypeColumn<SysJobFireEntityProxy> resultRef() {
            return column(SQLLongTypeColumn.class, "resultRef");
        }

        @Override
        public SQLLongTypeColumn<SysJobFireEntityProxy> id() {
            return column(SQLLongTypeColumn.class, "id");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysJobFireEntityProxy> createTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "createTime");
        }

        @Override
        public SQLLongTypeColumn<SysJobFireEntityProxy> createBy() {
            return column(SQLLongTypeColumn.class, "createBy");
        }

        @Override
        public SQLStringTypeColumn<SysJobFireEntityProxy> createIp() {
            return column(SQLStringTypeColumn.class, "createIp");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysJobFireEntityProxy> updateTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "updateTime");
        }

        @Override
        public SQLLongTypeColumn<SysJobFireEntityProxy> updateBy() {
            return column(SQLLongTypeColumn.class, "updateBy");
        }

        @Override
        public SQLStringTypeColumn<SysJobFireEntityProxy> updateIp() {
            return column(SQLStringTypeColumn.class, "updateIp");
        }

        @Override
        public SQLBooleanTypeColumn<SysJobFireEntityProxy> deleted() {
            return column(SQLBooleanTypeColumn.class, "deleted");
        }
    }

    /**
     * 节点实体代理桩：与 {@link FakeSysJobFireEntityProxy} 同理，覆盖属性方法返回记录调用的接口列代理
     */
    private static final class FakeSysNodeEntityProxy extends SysNodeEntityProxy {
        private final List<Call> calls;

        FakeSysNodeEntityProxy(List<Call> calls) {
            this.calls = calls;
        }

        @SuppressWarnings("unchecked")
        private <T> T column(Class<?> columnType, String prop) {
            return (T) Proxy.newProxyInstance(ClusterTestSupport.class.getClassLoader(), new Class<?>[]{columnType},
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
        public SQLStringTypeColumn<SysNodeEntityProxy> nodeId() {
            return column(SQLStringTypeColumn.class, "nodeId");
        }

        @Override
        public SQLStringTypeColumn<SysNodeEntityProxy> advertiseUrl() {
            return column(SQLStringTypeColumn.class, "advertiseUrl");
        }

        @Override
        public SQLStringTypeColumn<SysNodeEntityProxy> host() {
            return column(SQLStringTypeColumn.class, "host");
        }

        @Override
        public SQLIntegerTypeColumn<SysNodeEntityProxy> port() {
            return column(SQLIntegerTypeColumn.class, "port");
        }

        @Override
        public SQLAnyTypeColumn<SysNodeEntityProxy, NodeRole> role() {
            return column(SQLAnyTypeColumn.class, "role");
        }

        @Override
        public SQLLongTypeColumn<SysNodeEntityProxy> epoch() {
            return column(SQLLongTypeColumn.class, "epoch");
        }

        @Override
        public SQLAnyTypeColumn<SysNodeEntityProxy, NodeStatus> status() {
            return column(SQLAnyTypeColumn.class, "status");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysNodeEntityProxy> heartbeatTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "heartbeatTime");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysNodeEntityProxy> startTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "startTime");
        }

        @Override
        public SQLStringTypeColumn<SysNodeEntityProxy> version() {
            return column(SQLStringTypeColumn.class, "version");
        }

        @Override
        public SQLLongTypeColumn<SysNodeEntityProxy> id() {
            return column(SQLLongTypeColumn.class, "id");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysNodeEntityProxy> createTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "createTime");
        }

        @Override
        public SQLLongTypeColumn<SysNodeEntityProxy> createBy() {
            return column(SQLLongTypeColumn.class, "createBy");
        }

        @Override
        public SQLStringTypeColumn<SysNodeEntityProxy> createIp() {
            return column(SQLStringTypeColumn.class, "createIp");
        }

        @Override
        public SQLLocalDateTimeTypeColumn<SysNodeEntityProxy> updateTime() {
            return column(SQLLocalDateTimeTypeColumn.class, "updateTime");
        }

        @Override
        public SQLLongTypeColumn<SysNodeEntityProxy> updateBy() {
            return column(SQLLongTypeColumn.class, "updateBy");
        }

        @Override
        public SQLStringTypeColumn<SysNodeEntityProxy> updateIp() {
            return column(SQLStringTypeColumn.class, "updateIp");
        }

        @Override
        public SQLBooleanTypeColumn<SysNodeEntityProxy> deleted() {
            return column(SQLBooleanTypeColumn.class, "deleted");
        }
    }

    public static void applySqlAction(Object action, Object fake) {
        if (action == null) {
            return;
        }
        for (var name : List.of("accept", "apply")) {
            for (var method : action.getClass().getMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == 1) {
                    try {
                        //lambda 实现类为包私有合成类，需放开访问权限才能反射调用接口方法
                        method.setAccessible(true);
                        method.invoke(action, fake);
                        return;
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException("调用SQL动作失败", e);
                    }
                }
            }
        }
        throw new IllegalStateException("无法识别的SQL动作类型：" + action.getClass());
    }

    public static boolean setTo(List<Call> calls, String prop, Object value) {
        for (var call : calls) {
            if (call.prop().equals(prop) && "set".equals(call.method()) && call.args() != null
                    && call.args().length == 1 && Objects.equals(call.args()[0], value)) {
                return true;
            }
        }
        return false;
    }

    public static boolean setAction(List<Call> calls, String prop, String method) {
        for (var call : calls) {
            if (call.prop().equals(prop) && method.equals(call.method())) {
                return true;
            }
        }
        return false;
    }

    public static boolean called(List<Call> calls, String prop, String method) {
        for (var call : calls) {
            if (call.prop().equals(prop) && method.equals(call.method())) {
                return true;
            }
        }
        return false;
    }

    public static Optional<Object> setValue(List<Call> calls, String prop) {
        for (var call : calls) {
            if (call.prop().equals(prop) && "set".equals(call.method()) && call.args() != null && call.args().length == 1) {
                return Optional.ofNullable(call.args()[0]);
            }
        }
        return Optional.empty();
    }

    public static Optional<Object> callArg(List<Call> calls, String prop, String method) {
        for (var call : calls) {
            if (call.prop().equals(prop) && method.equals(call.method()) && call.args() != null && call.args().length == 1) {
                return Optional.ofNullable(call.args()[0]);
            }
        }
        return Optional.empty();
    }

    public static String proxyClassName(Class<?> entityType) {
        return entityType.getPackageName() + ".proxy." + entityType.getSimpleName() + "Proxy";
    }

    /**
     * 单次更新/删除链路的录制：calls 记录 setColumns/where 的字段与条件，affected 为 executeRows 返回值
     */
    public static final class MutationRun {
        public final List<Call> calls = new ArrayList<>();
        public long affected;
    }

    /**
     * EasyEntityQuery 代理桩：queryable/updatable/deletable/insertable 均由测试配置返回值与回调
     */
    public static final class FakeDb {
        public Function<Class<?>, Object> firstOrNull = _ -> null;
        public Function<Class<?>, List<?>> toList = _ -> List.of();
        public LongSupplier affected = () -> 1L;
        public LongSupplier insertRows = () -> 1L;
        public final List<MutationRun> updates = new CopyOnWriteArrayList<>();
        public final List<MutationRun> deletes = new CopyOnWriteArrayList<>();
        public final List<Object> inserts = new CopyOnWriteArrayList<>();
        public final AtomicInteger queryCalls = new AtomicInteger();
        public final AtomicInteger updatableCalls = new AtomicInteger();
        public final AtomicInteger deleteCalls = new AtomicInteger();
        public final AtomicInteger insertCalls = new AtomicInteger();
        public final EasyEntityQuery proxy;

        public FakeDb() {
            this.proxy = proxy(EasyEntityQuery.class, (p, method, args) -> switch (method.getName()) {
                case "queryable" -> {
                    queryCalls.incrementAndGet();
                    var entity = (Class<?>) args[0];
                    yield queryChain(entity);
                }
                case "updatable" -> {
                    updatableCalls.incrementAndGet();
                    yield mutationChain((Class<?>) args[0], updates,
                            args[0] instanceof Class<?> ? "com.easy.query.api.proxy.entity.update.ExpressionUpdatable"
                                    : "com.easy.query.api.proxy.entity.update.EntityUpdatable");
                }
                case "deletable" -> {
                    deleteCalls.incrementAndGet();
                    yield mutationChain((Class<?>) args[0], deletes,
                            args[0] instanceof Class<?> ? "com.easy.query.api.proxy.entity.delete.ExpressionDeletable"
                                    : "com.easy.query.api.proxy.entity.delete.EntityDeletable");
                }
                case "insertable" -> {
                    insertCalls.incrementAndGet();
                    if (args.length > 0 && args[0] != null) {
                        if (args[0] instanceof java.util.Collection<?> collection) {
                            inserts.addAll(collection);
                        } else {
                            inserts.add(args[0]);
                        }
                    }
                    yield proxy(com.easy.query.api.proxy.entity.insert.EntityInsertable.class,
                            (ip, im, ia) -> "executeRows".equals(im.getName()) ? insertRows.getAsLong() : defaultValue(im));
                }
                default -> defaultValue(method);
            });
        }

        private Object queryChain(Class<?> entity) {
            return proxy(EntityQueryable.class, (p, method, args) -> switch (method.getName()) {
                case "where", "whereById", "orderBy", "limit", "configure", "select" -> p;
                case "firstOrNull" -> firstOrNull.apply(entity);
                case "toList" -> toList.apply(entity);
                default -> defaultValue(method);
            });
        }

        @SuppressWarnings("unchecked")
        private Object mutationChain(Class<?> entity, List<MutationRun> sink, String chainInterface) {
            Class<?> proxyClass;
            Class<?> chainClass;
            try {
                proxyClass = Class.forName(proxyClassName(entity));
                chainClass = Class.forName(chainInterface);
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("未找到实体代理类：" + proxyClassName(entity), e);
            }
            var run = new MutationRun();
            return Proxy.newProxyInstance(ClusterTestSupport.class.getClassLoader(),
                    new Class<?>[]{chainClass},
                    (p, method, args) -> switch (method.getName()) {
                        case "setColumns", "where" -> {
                            applySqlAction(args[args.length - 1], fakeProxy(proxyClass, "", run.calls));
                            yield p;
                        }
                        case "executeRows" -> {
                            run.affected = affected.getAsLong();
                            sink.add(run);
                            yield run.affected;
                        }
                        default -> defaultValue(method);
                    });
        }
    }
}
