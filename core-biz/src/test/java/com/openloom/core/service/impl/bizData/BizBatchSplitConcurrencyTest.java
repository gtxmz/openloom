package com.openloom.core.service.impl.bizData;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.bizData.SysBizBatchRuleEntity;
import com.openloom.core.domain.event.Message;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.event.FlowInstanceEvent;
import com.openloom.core.listener.LockedListener;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.cache.ILockService;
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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 批量拆分并发语义钉子（H2）：流程审批通过事件在集群内广播到每个节点时，
 * 必须按目标模型持有 BIZ_DATA_EDIT 分布式锁（位于拆分事务之外、覆盖整个回调），
 * 后到节点在锁内由幂等判定跳过，不重复生成拆分数据、不触发误告警。
 */
class BizBatchSplitConcurrencyTest {
    private static final Long SRC_MODEL = 10L;
    private static final Long TARGET_MODEL = 9L;
    private static final Long DATA_ID = 20L;
    private static final Long INSTANCE_ID = 30L;
    private static final Long COMP_ID = 1L;

    /**
     * 事件线程会调用 AuthSupport.setCompId(compId)，无容器下 companyService 为空会阻断执行；
     * 注入仅返回 null 的桩（getById 返回 null 时跳过停用校验，仅写入线程上下文）
     */
    @BeforeEach
    void stubAuthSupport() throws Exception {
        setStaticField(AuthSupport.class, "companyService",
                proxy(ICompanyService.class, (p, method, args) -> defaultValue(method)));
    }

    @AfterEach
    void clearAuthSupport() throws Exception {
        setStaticField(AuthSupport.class, "companyService", null);
        AuthSupport.clear();
    }

    @Test
    void duplicateApproveEventsAreSerializedByLockAndSplitOnce() throws Exception {
        var service = UnsafeAllocator.allocate(BizBatchSplitService.class);
        var firstEntered = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var splitEntered = new AtomicInteger();
        var generated = new AtomicInteger();
        var noticeCalls = new AtomicInteger();
        var doneInstances = ConcurrentHashMap.<Long>newKeySet();
        var lockKeys = new CopyOnWriteArrayList<String>();
        var lockTimeouts = new CopyOnWriteArrayList<Long>();
        var locks = new ConcurrentHashMap<String, ReentrantLock>();

        var rule = new SysBizBatchRuleEntity();
        rule.setSrcModelId(SRC_MODEL);
        rule.setTargetModelId(TARGET_MODEL);

        var db = proxy(EasyEntityQuery.class, (p, method, args) -> switch (method.getName()) {
            case "queryable" -> queryStub(List.of(rule));
            default -> defaultValue(method);
        });
        setField(service, "db", db);

        var bizDataService = proxy(IBizDataService.class, (p, method, args) -> switch (method.getName()) {
            case "isDeleteFlow" -> false;
            case "splitBatchData" -> {
                var entered = splitEntered.incrementAndGet();
                if (entered == 1) {
                    firstEntered.countDown();
                    //持锁期间阻塞，让第二个线程停在锁等待上，验证串行化
                    releaseFirst.await(5, TimeUnit.SECONDS);
                }
                //模拟拆分事务内关联记录幂等判定：同一实例仅首次生成数据
                if (doneInstances.add((Long) args[2])) {
                    generated.incrementAndGet();
                    yield List.of(101L);
                }
                yield List.of();
            }
            default -> defaultValue(method);
        });
        setField(service, "bizDataService", bizDataService);

        var lockService = proxy(ILockService.class, (p, method, args) -> {
            if ("tryLock".equals(method.getName()) && args != null && args.length == 5
                    && args[4] instanceof LockedListener<?> listener) {
                var key = (String) args[0];
                lockKeys.add(key);
                lockTimeouts.add((Long) args[2]);
                var lock = locks.computeIfAbsent(key, _ -> new ReentrantLock());
                if (!lock.tryLock(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("等待锁超时：" + key);
                }
                try {
                    return listener.onLocked();
                } finally {
                    lock.unlock();
                }
            }
            return defaultValue(method);
        });
        setField(service, "lockService", lockService);

        var noticeService = proxy(INoticeService.class, (p, method, args) -> {
            noticeCalls.incrementAndGet();
            return defaultValue(method);
        });
        setField(service, "noticeService", noticeService);

        var event = new FlowInstanceEvent(BusinessType.ADD, FlowConst.STATE_APPROVED, INSTANCE_ID, "审批单",
                SRC_MODEL, DATA_ID, FlowConst.STATE_APPROVED, null, COMP_ID);
        var message = new Message<>(event, null, 0, COMP_ID, null, null);
        Method onFlowInstance = BizBatchSplitService.class.getDeclaredMethod("onFlowInstance", Message.class);
        onFlowInstance.setAccessible(true);

        var errors = new CopyOnWriteArrayList<Throwable>();
        var thread1 = new Thread(() -> invokeQuietly(onFlowInstance, service, message, errors), "split-a");
        var thread2 = new Thread(() -> invokeQuietly(onFlowInstance, service, message, errors), "split-b");
        thread1.start();
        assertTrue(firstEntered.await(5, TimeUnit.SECONDS), "首个线程未进入拆分回调");
        thread2.start();
        //第二个线程应被锁挡住，不会进入拆分回调
        Thread.sleep(150);
        assertEquals(1, splitEntered.get(), "第二个线程在锁外进入了拆分回调");
        releaseFirst.countDown();
        thread1.join(5000);
        thread2.join(5000);

        assertTrue(errors.isEmpty(), "并发拆分出现异常：" + errors);
        assertEquals(List.of(LockKey.BIZ_DATA_EDIT + TARGET_MODEL), lockKeys.stream().distinct().toList());
        assertTrue(lockTimeouts.stream().allMatch(t -> t == 120L), "锁等待时长应为 120 秒：" + lockTimeouts);
        assertEquals(2, splitEntered.get(), "两个事件都应进入锁内幂等判定");
        assertEquals(1, generated.get(), "重复事件不得生成第二份拆分数据");
        assertEquals(0, noticeCalls.get(), "幂等跳过不得触发失败告警");
    }

    private static void invokeQuietly(Method method, Object target, Object arg, List<Throwable> errors) {
        try {
            method.invoke(target, arg);
        } catch (Throwable e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            errors.add(cause);
        }
    }

    private static Object queryStub(List<SysBizBatchRuleEntity> rules) {
        return Proxy.newProxyInstance(BizBatchSplitConcurrencyTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "select", "orderBy", "whereById" -> p;
                    case "toList" -> rules;
                    default -> defaultValue(method);
                });
    }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(BizBatchSplitConcurrencyTest.class.getClassLoader(),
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
                //向上层基类查找（db 声明在 BaseService）
            }
        }
        throw new NoSuchFieldException(name);
    }
}
