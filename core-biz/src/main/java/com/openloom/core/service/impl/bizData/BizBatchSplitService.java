package com.openloom.core.service.impl.bizData;

import com.openloom.common.exception.LockTimeoutException;
import com.openloom.common.constant.LockKey;
import com.openloom.core.domain.bizData.SysBizBatchRuleEntity;
import com.openloom.core.domain.bizData.proxy.SysBizBatchRuleEntityProxy;
import com.openloom.core.domain.event.Message;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.notice.NoticeScopeType;
import com.openloom.core.domain.notice.NoticeType;
import com.openloom.core.domain.notice.SysNoticeDTO;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.event.FlowInstanceEvent;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.notice.INoticeService;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import com.openloom.core.service.impl.flow.FlowEngineService;
import com.openloom.core.service.impl.task.TaskService;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

/**
 * 批量拆分监听器：流程实例"审批通过"终态事件到达后，按业务数据批量拆分规则把申请单明细行拆为目标模型数据。
 * <p>事件由流程引擎在事务提交后异步发布（见 FlowEngineService.publishFlowEvent）；本类仅做事件过滤与规则编排，
 * 拆分执行在 {@link IBizDataService#splitBatchData} 的同事务内完成。订阅回调运行在事件总线线程：
 * 无登录用户，租户上下文按事件载荷显式设置（集群模式消费侧不复制发布方上下文，与 TaskService 订阅同款处理）。</p>
 * <p>集群下事件广播到全部节点，各节点都会进入本回调：外层按目标模型显式持有分布式锁（位于事务之外，
 * 保证事务提交后才解锁），后到节点排队进入锁后由拆分事务内的关联记录幂等判定直接跳过，避免重复生成数据。</p>
 */
@Component
@Slf4j
public class BizBatchSplitService extends BaseService<SysBizBatchRuleEntity, SysBizBatchRuleEntityProxy> {
    /**
     * 批量拆分分布式锁等待上限（秒）：需覆盖单次拆分事务耗时，等待期间由同一目标模型的拆分串行执行
     */
    private static final long SPLIT_LOCK_SECONDS = 120;

    @Inject
    private IEventBusService eventBusService;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private INoticeService noticeService;
    @Inject
    private ILockService lockService;

    @Init
    public void init() {
        eventBusService.subscribe(FlowInstanceEvent.class, this::onFlowInstance);
    }

    /**
     * 流程实例事件处理：仅"审批通过"触发批量拆分（终态事件的 action 即实例状态值，见 FlowEngineService.finishInstance）
     *
     * @param message 事件消息（含事件载荷与发布方租户信息）
     */
    private void onFlowInstance(Message<FlowInstanceEvent> message) {
        var event = message.data();
        if (!FlowConst.STATE_APPROVED.equals(event.action()) || event.modelId() == null || event.dataId() == null) {
            return;
        }
        var compId = event.compId() != null ? event.compId() : message.compId();
        if (compId == null) {
            log.warn("[bizBatchSplit]实例[{}]审批通过事件缺少租户信息，跳过批量拆分", event.instanceId());
            return;
        }
        AuthSupport.setCompId(compId);
        try {
            //删除流程审批通过即删除业务行；按 instanceId 任意状态识别（执行删除后申请行已 APPLIED），
            //避免对已删数据继续批量拆分
            if (bizDataService.isDeleteFlow(event.instanceId())) {
                log.info("[bizBatchSplit]实例[{}]为删除流程，跳过批量拆分", event.instanceId());
                return;
            }
            var rules = query(r -> r.srcModelId().eq(event.modelId())).toList();
            for (var rule : rules) {
                //锁覆盖整个拆分事务（提交后才解锁），同目标模型的并发拆分在此串行
                var newIds = lockService.tryLock(LockKey.BIZ_DATA_EDIT + rule.getTargetModelId(), "批量拆分",
                        SPLIT_LOCK_SECONDS, TimeUnit.SECONDS,
                        () -> bizDataService.splitBatchData(rule, event.dataId(), event.instanceId()));
                if (newIds != null && !newIds.isEmpty()) {
                    log.info("[bizBatchSplit]实例[{}]按规则[{}]批量拆分生成[{}]条数据",
                            event.instanceId(), rule.getId(), newIds.size());
                }
            }
        } catch (Exception e) {
            //订阅回调异常不回传发布方（异步发布吞异常）；不做自动重试，改为向租户管理员发紧急站内通知避免无人感知
            log.error("[bizBatchSplit]实例[{}]批量拆分失败", event.instanceId(), e);
            alertSplitFailure(event, e);
        } finally {
            AuthSupport.clear();
        }
    }

    /**
     * 批量拆分失败告警：按事件租户向管理员发紧急站内通知（上下文已在事件处理线程内显式设置）
     *
     * @param event 流程实例事件
     * @param e     失败原因
     */
    private void alertSplitFailure(FlowInstanceEvent event, Throwable e) {
        try {
            var compId = AuthSupport.getCompId();
            if (compId == null) {
                return;
            }
            var adminIds = db.queryable(SysUserEntity.class)
                    .where(u -> u.compId().eq(compId))
                    .where(u -> u.compAdmin().eq(true))
                    .select(u -> u.id()).toList();
            if (adminIds.isEmpty()) {
                log.warn("[bizBatchSplit]实例[{}]拆分失败，未找到租户[{}]管理员，跳过站内告警", event.instanceId(), compId);
                return;
            }
            var lockTimeout = isLockTimeout(e);
            var dto = new SysNoticeDTO();
            dto.setType(NoticeType.MESSAGE);
            dto.setTitle(lockTimeout ? "批量拆分异常（等待锁超时）" : "批量拆分异常");
            dto.setContent("流程实例[" + event.instanceId() + "]审批通过后的批量拆分执行失败，目标数据未生成，请核实。原因："
                    + (lockTimeout ? "等待锁超时；" : "") + (e == null ? "未知" : e.getMessage()));
            dto.setScopeType(NoticeScopeType.USER);
            dto.setUserIds(adminIds);
            dto.setUrgent(true);
            dto.setUrgentExp(LocalDateTime.now().plusMinutes(30));
            noticeService.sendNotice(dto);
        } catch (Throwable ex) {
            log.error("[bizBatchSplit]实例[{}]拆分失败告警发送失败", event.instanceId(), ex);
        }
    }

    /**
     * 异常链是否由锁等待超时引起（区分另一节点长时间持锁与锁内业务失败，告警文案据此标注）
     *
     * @param e 异常
     * @return 存在锁等待超时异常返回 true
     */
    static boolean isLockTimeout(Throwable e) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof LockTimeoutException) {
                return true;
            }
            var next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return false;
    }
}
