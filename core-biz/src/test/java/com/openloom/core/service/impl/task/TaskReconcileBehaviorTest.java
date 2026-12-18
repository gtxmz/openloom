package com.openloom.core.service.impl.task;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.core.constant.JobName;
import com.openloom.core.domain.task.SysTaskDTO;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;
import org.noear.solon.scheduling.annotation.Scheduled;
import org.noear.solon.scheduling.scheduled.JobHandler;
import org.noear.solon.scheduling.scheduled.JobHolder;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 定时任务期望态对账（H3）行为级验证：缺失补注册、cron/zone 漂移重建、多余移除、
 * 内置任务与非法 cron 跳过、重入保护。
 */
class TaskReconcileBehaviorTest {
    private static final String CRON_A = "0 0/5 * * * ? *";
    private static final String CRON_B = "0 0/10 * * * ? *";

    private static final class RecordedJobManager {
        final Map<String, JobHolder> jobs = new LinkedHashMap<>();
        final List<String> operations = new CopyOnWriteArrayList<>();
        final List<Scheduled> addedSchedules = new CopyOnWriteArrayList<>();
        IJobManager proxy;

        RecordedJobManager() {
            proxy = (IJobManager) Proxy.newProxyInstance(TaskReconcileBehaviorTest.class.getClassLoader(),
                    new Class<?>[]{IJobManager.class}, (p, method, args) -> switch (method.getName()) {
                        case "jobAdd" -> {
                            var name = (String) args[0];
                            var scheduled = (Scheduled) args[1];
                            var handler = (JobHandler) args[2];
                            operations.add("add:" + name);
                            addedSchedules.add(scheduled);
                            var holder = new JobHolder(proxy, name, scheduled, handler);
                            jobs.put(name, holder);
                            yield holder;
                        }
                        case "jobRemove" -> {
                            var name = (String) args[0];
                            operations.add("remove:" + name);
                            jobs.remove(name);
                            yield null;
                        }
                        case "jobGetAll" -> new LinkedHashMap<>(jobs);
                        case "jobExists" -> jobs.containsKey((String) args[0]);
                        default -> defaultValue(method);
                    });
        }

        void preload(String name, Scheduled scheduled) {
            jobs.put(name, new JobHolder(proxy, name, scheduled, _ -> {
            }));
        }
    }

    private static final class TestTaskService extends TaskService {
        @Override
        protected JobHandler buildJobHandler(SysTaskDTO task) {
            return _ -> {
            };
        }
    }

    private static final class Fixture {
        final TestTaskService service = UnsafeAllocator.allocate(TestTaskService.class);
        final RecordedJobManager jobManager = new RecordedJobManager();
        final AtomicInteger queryCalls = new AtomicInteger();
        List<SysTaskDTO> dbTasks = List.of();

        Fixture() throws Exception {
            setField(service, "type", SysTaskDTO.class);
            setField(service, "db", dbStub());
            setField(service, "jobManager", jobManager.proxy);
            setField(service, "reconciling", new AtomicBoolean(false));
        }

        private Object dbStub() {
            var query = Proxy.newProxyInstance(TaskReconcileBehaviorTest.class.getClassLoader(),
                    new Class<?>[]{EntityQueryable.class}, (p, method, args) -> switch (method.getName()) {
                        case "where", "configure", "select", "orderBy" -> p;
                        case "toList" -> dbTasks;
                        default -> defaultValue(method);
                    });
            return Proxy.newProxyInstance(TaskReconcileBehaviorTest.class.getClassLoader(),
                    new Class<?>[]{EasyEntityQuery.class}, (p, method, args) -> {
                        if ("queryable".equals(method.getName())) {
                            queryCalls.incrementAndGet();
                            return query;
                        }
                        return defaultValue(method);
                    });
        }
    }

    private static SysTaskDTO task(String name, String cron) {
        var dto = new SysTaskDTO();
        dto.setId(1L);
        dto.setName(name);
        dto.setCronExpression(cron);
        dto.setEnable(true);
        return dto;
    }

    @Test
    void missingScheduleIsRegisteredWithExpectedCronAndZone() throws Exception {
        var f = new Fixture();
        f.dbTasks = List.of(task("报表任务", CRON_A));

        f.service.reconcileTasks();

        assertEquals(List.of("add:报表任务"), f.jobManager.operations);
        var added = f.jobManager.jobs.get("报表任务");
        assertNotNull(added);
        assertEquals(CRON_A, added.getScheduled().cron());
        assertEquals(TaskService.resolveTaskZone(null), added.getScheduled().zone());
        assertTrue(added.getScheduled().enable());
    }

    @Test
    void changedCronRemovesThenReAdds() throws Exception {
        var f = new Fixture();
        f.dbTasks = List.of(task("报表任务", CRON_B));
        f.jobManager.preload("报表任务", new org.noear.solon.scheduling.ScheduledAnno()
                .name("报表任务").cron(CRON_A).zone(TaskService.resolveTaskZone(null)).enable(true));

        f.service.reconcileTasks();

        assertEquals(List.of("remove:报表任务", "add:报表任务"), f.jobManager.operations);
        assertEquals(CRON_B, f.jobManager.jobs.get("报表任务").getScheduled().cron());
    }

    @Test
    void changedZoneRemovesThenReAdds() throws Exception {
        var f = new Fixture();
        var drifted = task("报表任务", CRON_A);
        drifted.setZone("UTC");
        f.dbTasks = List.of(drifted);
        f.jobManager.preload("报表任务", new org.noear.solon.scheduling.ScheduledAnno()
                .name("报表任务").cron(CRON_A).zone(TaskService.resolveTaskZone(null)).enable(true));

        f.service.reconcileTasks();

        assertEquals(List.of("remove:报表任务", "add:报表任务"), f.jobManager.operations);
        assertEquals("UTC", f.jobManager.jobs.get("报表任务").getScheduled().zone());
    }

    @Test
    void matchingScheduleNeedsNoChange() throws Exception {
        var f = new Fixture();
        f.dbTasks = List.of(task("报表任务", CRON_A));
        var zone = TaskService.resolveTaskZone(null);
        f.jobManager.preload("报表任务", new org.noear.solon.scheduling.ScheduledAnno()
                .name("报表任务").cron(CRON_A).zone(zone).enable(true));

        f.service.reconcileTasks();

        assertTrue(f.jobManager.operations.isEmpty(), "一致时不应增删调度：" + f.jobManager.operations);
    }

    @Test
    void extraUserScheduleIsRemovedButBuiltinKept() throws Exception {
        var f = new Fixture();
        f.jobManager.preload("已删除任务", new org.noear.solon.scheduling.ScheduledAnno()
                .name("已删除任务").cron(CRON_A).enable(true));
        f.jobManager.preload(JobName.DAILY_CLEANUP, new org.noear.solon.scheduling.ScheduledAnno()
                .name(JobName.DAILY_CLEANUP).cron(CRON_A).enable(true));

        f.service.reconcileTasks();

        assertEquals(List.of("remove:已删除任务"), f.jobManager.operations);
        assertFalse(f.jobManager.jobs.containsKey("已删除任务"));
        assertTrue(f.jobManager.jobs.containsKey(JobName.DAILY_CLEANUP), "内置任务不得被对账移除");
    }

    @Test
    void builtinTaskInDbIsIgnored() throws Exception {
        var f = new Fixture();
        f.dbTasks = List.of(task(JobName.DAILY_CLEANUP, CRON_A));

        f.service.reconcileTasks();

        assertTrue(f.jobManager.operations.isEmpty(), "内置任务不归 TaskService 对账注册");
    }

    @Test
    void invalidCronIsSkippedAndResidualLocalScheduleRemoved() throws Exception {
        var f = new Fixture();
        f.dbTasks = List.of(task("坏任务", "not-a-cron"));
        f.jobManager.preload("坏任务", new org.noear.solon.scheduling.ScheduledAnno()
                .name("坏任务").cron(CRON_A).enable(true));

        f.service.reconcileTasks();

        assertEquals(List.of("remove:坏任务"), f.jobManager.operations);
        assertFalse(f.jobManager.jobs.containsKey("坏任务"));
    }

    @Test
    void reentrantReconcileSkipsWork() throws Exception {
        var f = new Fixture();
        setField(f.service, "reconciling", new AtomicBoolean(true));
        f.dbTasks = List.of(task("报表任务", CRON_A));

        f.service.reconcileTasks();

        assertEquals(0, f.queryCalls.get());
        assertTrue(f.jobManager.operations.isEmpty());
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
