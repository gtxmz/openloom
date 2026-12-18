package com.openloom.core.service.impl.flow;

import com.openloom.common.utils.ListUtils;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.domain.common.LockType;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.SysFlowTaskEntity;
import com.openloom.core.domain.flow.proxy.SysFlowTaskEntityProxy;
import com.openloom.core.event.FlowTaskEvent;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.annotation.Scheduled;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import com.openloom.core.kernel.base.CompEntity;

/**
 * 流程超时扫描器：分钟级扫描已到期的待办任务，按节点配置的超时动作处理（自动通过/自动退回/仅提醒）。
 * 无请求上下文，按实例的租户+发起人身份恢复；实例级锁与用户操作的 @Lock 同源（同key同分布式锁服务）串行互斥。
 */
@Component
@Valid
@XSlf4j
public class FlowTimeoutService extends BaseService<SysFlowTaskEntity, SysFlowTaskEntityProxy> {
    /**
     * 分批扫描每批任务数，避免积压时一次性加载全量结果导致内存溢出
     */
    private static final int SCAN_BATCH = 500;

    @Inject
    private IJobManager jobManager;
    @Inject
    private ILockService lockService;
    @Inject
    private IFlowEngineService flowEngineService;
    @Inject
    private FlowScriptAssistant scriptAssistant;
    @Inject
    private IEventBusService eventBusService;

    /**
     * 启动时注册分钟级扫描任务（所有节点统一注册，是否执行由协调层按 LEADER_ONLY 认领决定）
     */
    @Init
    public void init() {
        if (jobManager.jobExists(FlowConst.JOB_TIMEOUT_SCAN)) {
            return;
        }
        Scheduled scheduled = new ScheduledAnno()
                .name(FlowConst.JOB_TIMEOUT_SCAN)
                .cron(FlowConst.CRON_TIMEOUT_SCAN)
                .enable(true)
                .zone("Asia/Shanghai");
        jobManager.jobAdd(FlowConst.JOB_TIMEOUT_SCAN, scheduled, _ -> scanTimeout());
    }

    /**
     * 扫描已到期且未处理的待办任务：按id游标分批查询（每批{@link #SCAN_BATCH}条，游标单调递增因此批间任务办结/新增不会漏扫或重复），按实例分组后逐实例加锁处理（单实例异常不影响其他实例）。
     * <p>扫描条件排除已提醒任务（{@code timeoutNotified} 为 true）：仅提醒动作提醒一次后即置位，
     * 若不排除，已提醒任务会在每轮扫描重复命中、重复抢实例锁，白耗锁与查询。转办/重置会派生新任务行
     * （timeoutNotified 为空），新行照常进入扫描，提醒语义仍为「一次」。</p>
     */
    public void scanTimeout() {
        var now = LocalDateTime.now();
        long lastId = 0;
        while (true) {
            Long cursor = lastId;//lambda捕获需effectively final
            var tasks = db.queryable(SysFlowTaskEntity.class)
                    .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                    .where(t -> t.timeoutAction().isNotNull())
                    .where(t -> t.dueTime().le(now))
                    //独立 AND 分组：仅排除「已提醒」的历史行，不影响 id 游标与 state 条件
                    .where(t -> t.or(() -> {
                        t.timeoutNotified().isNull();
                        t.timeoutNotified().eq(false);
                    }))
                    .where(t -> t.id().gt(cursor))
                    .orderBy(t -> t.id().asc())
                    .limit(0, SCAN_BATCH).toList();
            if (ListUtils.isEmpty(tasks)) {
                return;
            }
            lastId = tasks.getLast().getId();
            var byInstance = new LinkedHashMap<Long, List<SysFlowTaskEntity>>();
            tasks.forEach(t -> byInstance.computeIfAbsent(t.getInstanceId(), _ -> new ArrayList<>()).add(t));
            for (var entry : byInstance.entrySet()) {
                try {
                    handleInstanceTimeout(entry.getKey(), entry.getValue());
                } catch (Throwable e) {
                    log.error("流程实例[{}]超时处理异常", entry.getKey(), e);
                }
            }
            if (tasks.size() < SCAN_BATCH) {
                return;
            }
        }
    }

    /**
     * 处理单个实例的超时任务：恢复请求上下文后持实例级锁逐个处理（锁内重读任务状态防并发重复处理）
     *
     * @param instanceId 实例ID
     * @param tasks      该实例下扫描命中的待办任务（可能已过期，锁内重查）
     */
    private void handleInstanceTimeout(Long instanceId, List<SysFlowTaskEntity> tasks) {
        //扫描时无会话租户，需跳过CompEntity自动追加的comp_id过滤，租户由实例数据在下方恢复
        var instance = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .whereById(instanceId).firstOrNull();
        if (instance == null || (!FlowConst.STATE_RUNNING.equals(instance.getState())
                && !FlowConst.STATE_REJECTED.equals(instance.getState()))) {
            return;
        }
        try {
            //恢复请求上下文：发起人身份 + 实例租户（超时动作与站内信依赖登录上下文）
            var userInfo = AuthSupport.getUserInfo(instance.getInitiatorId());
            if (userInfo != null) {
                AuthSupport.setUserInfo(userInfo, false);
            }
            AuthSupport.setCompId(instance.getCompId());
            lockService.tryLock(LockKey.FLOW_OPERATE + instanceId, "流程超时", LockType.NORMAL, 10, TimeUnit.SECONDS, () -> {
                for (var task : tasks) {
                    try {
                        handleTaskTimeout(instance, task.getId());
                    } catch (Throwable e) {
                        log.error("流程任务[{}]超时处理异常", task.getId(), e);
                    }
                }
            });
        } catch (Throwable e) {
            //抢锁失败（用户正在操作）或其他异常：跳过，下轮扫描重试；业务异常已在锁内逐任务记录日志的不重复输出
            log.warn("流程实例[{}]超时处理跳过: {}", instanceId, e.getMessage());
        } finally {
            AuthSupport.clear();
        }
    }

    /**
     * 处理单个超时任务（锁内重读最新状态，按超时动作分派）
     *
     * @param instance 所属实例（仅取标题通知文案用）
     * @param taskId   任务ID（扫描命中，锁内重查）
     */
    private void handleTaskTimeout(SysFlowInstanceEntity instance, Long taskId) {
        var task = db.queryable(SysFlowTaskEntity.class).whereById(taskId).firstOrNull();
        if (task == null || !FlowConst.TASK_PENDING.equals(task.getState())) {
            return;//已处理（等待锁期间被并发办结）
        }
        if (task.getDueTime() == null || task.getDueTime().isAfter(LocalDateTime.now())) {
            return;//截止时间变化（如转办派生任务重新计算），本轮不处理
        }
        switch (task.getTimeoutAction() == null ? "" : task.getTimeoutAction()) {
            case FlowConst.TIMEOUT_AUTO_PASS -> flowEngineService.autoPass(task.getId());
            case FlowConst.TIMEOUT_AUTO_REJECT -> flowEngineService.autoReject(task.getId());
            case FlowConst.TIMEOUT_NOTIFY -> {
                if (Boolean.TRUE.equals(task.getTimeoutNotified())) {
                    return;
                }
                scriptAssistant.sendSiteMessage(List.of(task.getAssigneeId()),
                        "审批提醒: " + instance.getTitle(),
                        "流程[" + instance.getTitle() + "]的节点[" + task.getNodeName() + "]已超时，请尽快处理",
                        "/bizForm?instanceId=" + instance.getId(),
                        task.getId(), instance.getId());
                db.updatable(SysFlowTaskEntity.class)
                        .setColumns(t -> t.timeoutNotified().set(true))
                        .whereById(task.getId()).executeRows();
                eventBusService.publishAsync(new FlowTaskEvent(BusinessType.UPDATE, FlowConst.TIMEOUT_NOTIFY,
                        instance.getId(), task.getId(), task.getNodeName(), task.getAssigneeId(), null,
                        AuthSupport.getCompId()));
            }
            default -> log.warn("流程任务[{}]的超时动作[{}]不支持，已跳过", taskId, task.getTimeoutAction());
        }
    }
}
