package com.openloom.core.interceptor;

import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.constant.JobTriggerType;
import com.openloom.core.domain.task.SysTaskDTO;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.service.task.IJobCoordinator;
import com.openloom.core.service.task.ITaskService;
import com.openloom.core.service.task.JobClaim;
import com.openloom.core.service.task.JobTrigger;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.utils.TaskUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.noear.solon.core.handle.Context;
import org.noear.solon.scheduling.scheduled.Job;
import org.noear.solon.scheduling.scheduled.JobHandler;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 定时任务拦截器行为级验证：任务不存在/已禁用时认领后跳过且不执行执行体、
 * 执行期租约续租守护启动与停止语义。
 */
class JobInterceptorImplTest {
    private static final LocalDateTime FIRE_TIME = LocalDateTime.of(2026, 12, 15, 10, 0, 0);

    @AfterEach
    void clearTaskContext() {
        TaskUtils.clear();
    }

    private static JobClaim claim(String jobKey, Long taskId, Long fireId) {
        return new JobClaim(fireId, jobKey, taskId, FIRE_TIME, "*",
                JobScheduleMode.CLUSTER_SINGLE, JobTriggerType.CRON, 1, 3, "node-a", 1L);
    }

    private static Job job(String name) {
        return new Job() {
            @Override
            public String getName() {
                return name;
            }

            @Override
            public org.noear.solon.scheduling.annotation.Scheduled getScheduled() {
                return null;
            }

            @Override
            public Context getContext() {
                return null;
            }
        };
    }

    private static JobInterceptorImpl interceptor(ITaskService taskService, IJobCoordinator coordinator) {
        var interceptor = new JobInterceptorImpl();
        interceptor.taskService = taskService;
        interceptor.jobCoordinator = coordinator;
        interceptor.nodeRegistry = (INodeRegistryService) Proxy.newProxyInstance(
                JobInterceptorImplTest.class.getClassLoader(), new Class<?>[]{INodeRegistryService.class},
                (p, method, args) -> "getNodeId".equals(method.getName()) ? "node-a" : null);
        interceptor.logService = (ILogService) Proxy.newProxyInstance(
                JobInterceptorImplTest.class.getClassLoader(), new Class<?>[]{ILogService.class},
                (p, method, args) -> null);
        interceptor.userService = (IUserService) Proxy.newProxyInstance(
                JobInterceptorImplTest.class.getClassLoader(), new Class<?>[]{IUserService.class},
                (p, method, args) -> null);
        return interceptor;
    }

    @Test
    void missingUserTaskIsSkippedAfterClaim() throws Throwable {
        TaskUtils.setFireTimeOverride(FIRE_TIME);
        var skipped = new AtomicReference<JobClaim>();
        var reason = new AtomicReference<String>();
        var skipCount = new AtomicInteger();
        var handlerCalls = new AtomicInteger();
        var taskService = (ITaskService) Proxy.newProxyInstance(JobInterceptorImplTest.class.getClassLoader(),
                new Class<?>[]{ITaskService.class}, (p, method, args) -> switch (method.getName()) {
                    case "getTask" -> null;
                    default -> null;
                });
        var coordinator = (IJobCoordinator) Proxy.newProxyInstance(JobInterceptorImplTest.class.getClassLoader(),
                new Class<?>[]{IJobCoordinator.class}, (p, method, args) -> switch (method.getName()) {
                    case "claim" -> {
                        var trigger = (JobTrigger) args[0];
                        yield Optional.of(claim(trigger.jobKey(), trigger.taskId(), 99L));
                    }
                    case "skip" -> {
                        skipped.set((JobClaim) args[0]);
                        reason.set((String) args[1]);
                        skipCount.incrementAndGet();
                        yield null;
                    }
                    default -> null;
                });
        var interceptor = interceptor(taskService, coordinator);
        JobHandler handler = _ -> handlerCalls.incrementAndGet();

        interceptor.doIntercept(job("用户任务X"), handler);

        assertEquals(1, skipCount.get());
        assertEquals("任务不存在", reason.get());
        assertEquals(99L, skipped.get().fireId());
        assertEquals(0, handlerCalls.get(), "任务不存在不得执行执行体");
    }

    @Test
    void disabledTaskIsSkippedAfterClaim() throws Throwable {
        TaskUtils.setFireTimeOverride(FIRE_TIME);
        var skipped = new AtomicReference<JobClaim>();
        var reason = new AtomicReference<String>();
        var handlerCalls = new AtomicInteger();
        var disabled = new SysTaskDTO();
        disabled.setId(7L);
        disabled.setName("禁用任务");
        disabled.setEnable(false);
        disabled.setScheduleMode(JobScheduleMode.CLUSTER_SINGLE.name());
        var taskService = (ITaskService) Proxy.newProxyInstance(JobInterceptorImplTest.class.getClassLoader(),
                new Class<?>[]{ITaskService.class}, (p, method, args) -> switch (method.getName()) {
                    case "getTask" -> disabled;
                    default -> null;
                });
        var coordinator = (IJobCoordinator) Proxy.newProxyInstance(JobInterceptorImplTest.class.getClassLoader(),
                new Class<?>[]{IJobCoordinator.class}, (p, method, args) -> switch (method.getName()) {
                    case "claim" -> {
                        var trigger = (JobTrigger) args[0];
                        yield Optional.of(claim(trigger.jobKey(), trigger.taskId(), 100L));
                    }
                    case "skip" -> {
                        skipped.set((JobClaim) args[0]);
                        reason.set((String) args[1]);
                        yield null;
                    }
                    default -> null;
                });
        var interceptor = interceptor(taskService, coordinator);
        JobHandler handler = _ -> handlerCalls.incrementAndGet();

        interceptor.doIntercept(job("禁用任务"), handler);

        assertEquals("任务已禁用", reason.get());
        assertEquals(100L, skipped.get().fireId());
        assertEquals(0, handlerCalls.get(), "已禁用任务不得执行执行体");
    }

    @Test
    void leaseRenewerRenewsPeriodicallyAndStopsCleanly() throws Exception {
        var renewCount = new AtomicInteger();
        var firstRenew = new CountDownLatch(1);
        var coordinator = (IJobCoordinator) Proxy.newProxyInstance(JobInterceptorImplTest.class.getClassLoader(),
                new Class<?>[]{IJobCoordinator.class}, (p, method, args) -> switch (method.getName()) {
                    case "claimLeaseSeconds" -> 3L;
                    case "renew" -> {
                        renewCount.incrementAndGet();
                        firstRenew.countDown();
                        yield true;
                    }
                    default -> null;
                });
        var interceptor = interceptor((ITaskService) Proxy.newProxyInstance(
                JobInterceptorImplTest.class.getClassLoader(), new Class<?>[]{ITaskService.class},
                (p, method, args) -> null), coordinator);

        Method start = JobInterceptorImpl.class.getDeclaredMethod("startLeaseRenewer", JobClaim.class);
        start.setAccessible(true);
        Object guard = start.invoke(interceptor, claim("job-a", 1L, 99L));

        assertTrue(firstRenew.await(3, TimeUnit.SECONDS), "租约续租线程应被周期性调用");
        Thread.sleep(50);
        int beforeStop = renewCount.get();
        Method stop = guard.getClass().getDeclaredMethod("stop");
        stop.setAccessible(true);
        stop.invoke(guard);
        Thread.sleep(1300);
        assertEquals(beforeStop, renewCount.get(), "停止后不得继续续租");
    }

    @Test
    void leaseRenewerIsSkippedWhenClaimHasNoFireId() throws Exception {
        var coordinator = (IJobCoordinator) Proxy.newProxyInstance(JobInterceptorImplTest.class.getClassLoader(),
                new Class<?>[]{IJobCoordinator.class}, (p, method, args) -> null);
        var interceptor = interceptor((ITaskService) Proxy.newProxyInstance(
                JobInterceptorImplTest.class.getClassLoader(), new Class<?>[]{ITaskService.class},
                (p, method, args) -> null), coordinator);
        Method start = JobInterceptorImpl.class.getDeclaredMethod("startLeaseRenewer", JobClaim.class);
        start.setAccessible(true);

        assertNull(start.invoke(interceptor, claim("job-a", null, null)));
    }
}
