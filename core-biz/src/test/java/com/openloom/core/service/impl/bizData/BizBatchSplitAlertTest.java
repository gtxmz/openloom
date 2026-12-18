package com.openloom.core.service.impl.bizData;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.LockException;
import com.openloom.common.exception.LockTimeoutException;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.notice.NoticeScopeType;
import com.openloom.core.domain.notice.NoticeType;
import com.openloom.core.domain.notice.SysNoticeDTO;
import com.openloom.core.event.FlowInstanceEvent;
import com.openloom.core.service.company.ICompanyService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.notice.INoticeService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 批量拆分告警（H2）行为级验证：等待锁超时与锁内业务失败告警文案区分，
 * 告警按事件租户发给管理员并标记紧急，异常 cause 链含自环时不得死循环。
 */
class BizBatchSplitAlertTest {
    private static final Long INSTANCE_ID = 30L;
    private static final Long COMP_ID = 5L;

    @BeforeEach
    void stubAuthSupport() throws Exception {
        setStaticField(AuthSupport.class, "companyService",
                proxy(ICompanyService.class, (p, method, args) -> defaultValue(method)));
        AuthSupport.setCompId(COMP_ID);
    }

    @AfterEach
    void clearAuthSupport() throws Exception {
        setStaticField(AuthSupport.class, "companyService", null);
        AuthSupport.clear();
    }

    @Test
    void lockTimeoutExceptionIsDetectedDirectlyAndViaCauseChain() {
        assertTrue(BizBatchSplitService.isLockTimeout(new LockTimeoutException("等待锁超时")));
        assertTrue(BizBatchSplitService.isLockTimeout(
                new BusinessException("包装异常", new LockTimeoutException("等待锁超时"))));
        assertFalse(BizBatchSplitService.isLockTimeout(new LockException("锁内业务异常")));
        assertFalse(BizBatchSplitService.isLockTimeout(new BusinessException("普通异常")));
        assertFalse(BizBatchSplitService.isLockTimeout(null));
    }

    @Test
    void selfReferentialCauseChainDoesNotLoop() {
        var self = new Throwable() {
            @Override
            public synchronized Throwable getCause() {
                return this;
            }
        };
        assertFalse(BizBatchSplitService.isLockTimeout(self));
    }

    @Test
    void lockTimeoutAlertMarksWaitTimeoutAndIsUrgent() throws Exception {
        var captured = new AtomicReference<SysNoticeDTO>();
        var service = service(List.of(11L, 22L), captured);

        invokeAlert(service, new BusinessException("等待锁超时",
                new LockTimeoutException("等待锁超时，key=BIZ_DATA_EDIT")));

        var dto = captured.get();
        assertNotNull(dto, "锁等待超时应发送告警通知");
        assertEquals(NoticeType.MESSAGE, dto.getType());
        assertEquals("批量拆分异常（等待锁超时）", dto.getTitle());
        assertTrue(dto.getContent().contains("流程实例[" + INSTANCE_ID + "]"));
        assertTrue(dto.getContent().contains("原因：等待锁超时；"), "内容需显式标注等待锁超时：" + dto.getContent());
        assertEquals(NoticeScopeType.USER, dto.getScopeType());
        assertEquals(List.of(11L, 22L), dto.getUserIds());
        assertTrue(dto.getUrgent());
        assertNotNull(dto.getUrgentExp());
    }

    @Test
    void ordinaryBusinessFailureAlertHasNoLockTimeoutMark() throws Exception {
        var captured = new AtomicReference<SysNoticeDTO>();
        var service = service(List.of(11L), captured);

        invokeAlert(service, new RuntimeException("目标表写入失败"));

        var dto = captured.get();
        assertNotNull(dto);
        assertEquals("批量拆分异常", dto.getTitle());
        assertFalse(dto.getContent().contains("等待锁超时"));
        assertTrue(dto.getContent().endsWith("原因：目标表写入失败"));
        assertTrue(dto.getUrgent());
    }

    @Test
    void noAdminSkipsAlert() throws Exception {
        var captured = new AtomicReference<SysNoticeDTO>();
        var service = service(List.of(), captured);

        invokeAlert(service, new LockTimeoutException("等待锁超时"));

        assertNull(captured.get(), "无管理员时不得发送告警");
    }

    private static BizBatchSplitService service(List<Long> adminIds, AtomicReference<SysNoticeDTO> captured)
            throws Exception {
        var service = UnsafeAllocator.allocate(BizBatchSplitService.class);
        var query = Proxy.newProxyInstance(BizBatchSplitAlertTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class}, (p, method, args) -> switch (method.getName()) {
                    case "where", "select", "orderBy" -> p;
                    case "toList" -> adminIds;
                    default -> defaultValue(method);
                });
        var db = proxy(EasyEntityQuery.class, (p, method, args) -> "queryable".equals(method.getName()) ? query : null);
        setField(service, "db", db);
        setField(service, "noticeService", proxy(INoticeService.class, (p, method, args) -> {
            if ("sendNotice".equals(method.getName()) && args != null && args[0] instanceof SysNoticeDTO dto) {
                captured.set(dto);
            }
            return defaultValue(method);
        }));
        //不实际发送事件，避免订阅链路容器依赖
        setField(service, "lockService", proxy(com.openloom.core.service.cache.ILockService.class,
                (p, method, args) -> defaultValue(method)));
        setField(service, "bizDataService", proxy(com.openloom.core.service.bizData.IBizDataService.class,
                (p, method, args) -> defaultValue(method)));
        setField(service, "eventBusService", proxy(com.openloom.core.service.event.IEventBusService.class,
                (p, method, args) -> defaultValue(method)));
        return service;
    }

    private static void invokeAlert(BizBatchSplitService service, Throwable error) throws Exception {
        var event = new FlowInstanceEvent(BusinessType.ADD, FlowConst.STATE_APPROVED, INSTANCE_ID, "审批单",
                10L, 20L, FlowConst.STATE_APPROVED, null, COMP_ID);
        Method alert = BizBatchSplitService.class.getDeclaredMethod("alertSplitFailure",
                FlowInstanceEvent.class, Throwable.class);
        alert.setAccessible(true);
        alert.invoke(service, event, error);
    }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(BizBatchSplitAlertTest.class.getClassLoader(),
                new Class<?>[]{type}, handler));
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
        var field = findField(target.getClass(), name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void setStaticField(Class<?> type, String name, Object value) throws Exception {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    private static java.lang.reflect.Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                //向上层基类查找
            }
        }
        throw new NoSuchFieldException(name);
    }
}
