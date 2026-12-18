package com.openloom.core.service.impl.dydatasource;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.domain.event.Message;
import com.openloom.core.event.JdbcDriverEvent;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 驱动运行时事件测试：仅处理其他节点的 DELETE 事件并关闭对应类加载器，本节点与其他动作不重复处理。
 */
class JdbcDriverRuntimeRegistryEventTest {

    @Test
    void deletesLocalRuntimeOnlyOnOtherNodeDeleteEvent() throws Exception {
        IdUtils.setWorkerId(1);
        var registry = UnsafeAllocator.allocate(JdbcDriverRuntimeRegistry.class);
        Map<Long, JdbcDriverRuntimeRegistry.DriverRuntime> runtimes = new ConcurrentHashMap<>();
        setField(registry, "runtimes", runtimes);
        runtimes.put(5L, newRuntime(5L));
        runtimes.put(6L, newRuntime(6L));

        //本节点发出的事件不重复处理
        registry.onJdbcDriverEvent(new Message<>(new JdbcDriverEvent(BusinessType.DELETE, 5L), null, 1));
        assertTrue(runtimes.containsKey(5L));
        //非删除动作不关闭类加载器
        registry.onJdbcDriverEvent(new Message<>(new JdbcDriverEvent(BusinessType.UPDATE, 5L), null, 2));
        assertTrue(runtimes.containsKey(5L));
        //其他节点的删除事件关闭对应运行态，且不影响其他驱动
        registry.onJdbcDriverEvent(new Message<>(new JdbcDriverEvent(BusinessType.DELETE, 5L), null, 2));
        assertFalse(runtimes.containsKey(5L));
        assertTrue(runtimes.containsKey(6L));
        //空事件安全忽略
        registry.onJdbcDriverEvent(null);
        registry.onJdbcDriverEvent(new Message<>(null, null, 2));
    }

    @Test
    void pruneAbsentClosesRemovedDriversOnly() throws Exception {
        var registry = UnsafeAllocator.allocate(JdbcDriverRuntimeRegistry.class);
        Map<Long, JdbcDriverRuntimeRegistry.DriverRuntime> runtimes = new ConcurrentHashMap<>();
        setField(registry, "runtimes", runtimes);
        runtimes.put(5L, newRuntime(5L));
        runtimes.put(6L, newRuntime(6L));

        //null 表示未知，不做清理
        assertEquals(0, registry.pruneAbsent(null));
        assertTrue(runtimes.containsKey(5L));
        assertTrue(runtimes.containsKey(6L));

        //仅清理数据库中已不存在的驱动运行时
        assertEquals(1, registry.pruneAbsent(java.util.Set.of(5L)));
        assertTrue(runtimes.containsKey(5L));
        assertFalse(runtimes.containsKey(6L));

        //数据库无任何驱动时全部清理
        assertEquals(1, registry.pruneAbsent(java.util.Set.of()));
        assertFalse(runtimes.containsKey(5L));
    }

    private static JdbcDriverRuntimeRegistry.DriverRuntime newRuntime(Long driverId) throws Exception {
        var loader = new JarMemoryClassLoader("jdbc-driver-" + driverId, List.of(), ClassLoader.getSystemClassLoader());
        Constructor<JdbcDriverRuntimeRegistry.DriverRuntime> ctor =
                JdbcDriverRuntimeRegistry.DriverRuntime.class.getDeclaredConstructor(Long.class, JarMemoryClassLoader.class);
        ctor.setAccessible(true);
        return ctor.newInstance(driverId, loader);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        var field = JdbcDriverRuntimeRegistry.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
