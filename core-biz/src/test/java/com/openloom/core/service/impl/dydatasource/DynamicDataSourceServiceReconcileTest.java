package com.openloom.core.service.impl.dydatasource;

import com.easy.query.solon.integration.option.DatabaseEnum;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceEntity;
import com.openloom.core.domain.event.Message;
import com.openloom.core.event.DynamicDataSourceEvent;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态数据源运行态对账测试：配置指纹、事件过滤与本节点启动失败的明确错误语义。
 */
class DynamicDataSourceServiceReconcileTest {

    @Test
    void fingerprintCoversPoolAffectingFields() {
        var base = entity("ds-a");
        String fp = DynamicDataSourceService.fingerprint(base);
        assertEquals(fp, DynamicDataSourceService.fingerprint(entity("ds-a")));

        var changedUrl = entity("ds-a");
        changedUrl.setJdbcUrl("jdbc:mysql://b:3306/x");
        assertNotEquals(fp, DynamicDataSourceService.fingerprint(changedUrl));

        var changedPassword = entity("ds-a");
        changedPassword.setPassword("new-pass");
        assertNotEquals(fp, DynamicDataSourceService.fingerprint(changedPassword));

        var changedPool = entity("ds-a");
        changedPool.setMaxPoolSize(20);
        assertNotEquals(fp, DynamicDataSourceService.fingerprint(changedPool));

        var changedDriver = entity("ds-a");
        changedDriver.setDriverId(88L);
        assertNotEquals(fp, DynamicDataSourceService.fingerprint(changedDriver));

        var changedName = entity("ds-b");
        assertNotEquals(fp, DynamicDataSourceService.fingerprint(changedName));
    }

    @Test
    void fingerprintIsNullSafe() {
        var entity = new SysDynamicDataSourceEntity();
        assertDoesNotThrow(() -> DynamicDataSourceService.fingerprint(entity));
    }

    @Test
    void eventHandlerIgnoresSelfNodeAndReconcilesOtherNode() throws Exception {
        IdUtils.setWorkerId(1);
        var service = newService(RecordingService.class);
        var recorder = (RecordingService) service;

        recorder.onDataSourceEvent(new Message<>(new DynamicDataSourceEvent(BusinessType.UPDATE, 5L), null, 1));
        recorder.onDataSourceEvent(new Message<>(new DynamicDataSourceEvent(BusinessType.UPDATE, 6L), null, 2));
        recorder.onDataSourceEvent(new Message<>(new DynamicDataSourceEvent(BusinessType.DELETE, 7L), null, 2));
        recorder.onDataSourceEvent(null);
        recorder.onDataSourceEvent(new Message<>(null, null, 2));

        assertEquals(List.of(6L, 7L), recorder.reconciled);
    }

    @Test
    void ensureLocalRuntimeFailureKeepsCauseAndClearMessage() throws Exception {
        var service = newService(FailingService.class);
        var entity = entity("ds-fail");
        entity.setId(1L);

        var ex = assertThrows(ArgumentException.class, () -> service.ensureLocalRuntime(entity));
        assertTrue(ex.getMessage().contains("在本节点启动失败"), ex.getMessage());
        assertTrue(ex.getMessage().contains("boom"), ex.getMessage());
        assertTrue(ex.getCause() instanceof IllegalStateException);
    }

    @Test
    void reconcileIdSwallowsQueryFailureWithoutThrowing() throws Exception {
        var service = newService(DynamicDataSourceService.class);
        //db 未注入时查询失败只记录日志，不影响调用方
        assertDoesNotThrow(() -> service.reconcileId(99L));
        assertDoesNotThrow(() -> service.reconcileId(null));
    }

    private static SysDynamicDataSourceEntity entity(String name) {
        var entity = new SysDynamicDataSourceEntity();
        entity.setName(name);
        entity.setJdbcUrl("jdbc:mysql://a:3306/x");
        entity.setUsername("root");
        entity.setPassword("p1");
        entity.setDriverClassName("com.mysql.cj.jdbc.Driver");
        entity.setMaxPoolSize(10);
        entity.setDbType(DatabaseEnum.MYSQL);
        return entity;
    }

    private static <T extends DynamicDataSourceService> T newService(Class<T> type) throws Exception {
        var service = UnsafeAllocator.allocate(type);
        setField(service, "runtimes", new ConcurrentHashMap<Long, DynamicDataSourceService.ManagedRuntime>());
        setField(service, "runtimeLock", new ReentrantLock());
        return service;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = DynamicDataSourceService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /**
     * 记录 reconcileId 调用的测试子类
     */
    private static final class RecordingService extends DynamicDataSourceService {
        private List<Long> reconciled;

        @Override
        public void reconcileId(Long id) {
            if (reconciled == null) {
                reconciled = new ArrayList<>();
            }
            reconciled.add(id);
        }
    }

    /**
     * 本地运行态对账固定失败的测试子类
     */
    private static final class FailingService extends DynamicDataSourceService {
        @Override
        protected void reconcileEntityLocked(SysDynamicDataSourceEntity entity) {
            throw new IllegalStateException("boom");
        }
    }
}
