package com.openloom.core.service.impl.flow;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowTaskEntity;
import com.openloom.core.event.FlowTaskEvent;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 待办批量取消的事件构造（FlowStaticSupport.buildCancelEvents）：取消前仍为待办的每个任务
 * 一条 cancel 事件，字段取任务快照，租户取任务所属实例；无快照时不产生事件。
 *
 * <p>只覆盖纯构造逻辑，不经过事件总线与事务工具——无容器环境无法初始化 Solon 上下文，
 * 发布环节由端到端验证覆盖。</p>
 */
class FlowCancelEventTest {

    @Test
    void eachPendingTaskBuildsCancelEvent() {
        var compIdMap = new HashMap<Long, Long>();
        compIdMap.put(901L, 7L);
        compIdMap.put(902L, 8L);

        var events = FlowStaticSupport.buildCancelEvents(List.of(
                task(11, 901, "部门审批", 101), task(12, 902, "财务审批", 102),
                task(13, 901, "部门审批", 103)), compIdMap, 99L);

        assertEquals(3, events.size(), "三条待办各一条取消事件");
        var first = events.get(0);
        assertEquals(BusinessType.UPDATE, first.type());
        assertEquals(FlowConst.ACTION_CANCEL, first.action());
        assertEquals(901L, first.instanceId());
        assertEquals(11L, first.taskId());
        assertEquals("部门审批", first.nodeName());
        assertEquals(101L, first.assigneeId());
        assertEquals(99L, first.operatorId());
        assertEquals(7L, first.compId(), "租户取自任务所属实例");
        var second = events.get(1);
        assertEquals(12L, second.taskId());
        assertEquals(102L, second.assigneeId());
        assertEquals(8L, second.compId(), "不同实例取各自租户");
        var third = events.get(2);
        assertEquals(13L, third.taskId());
        assertEquals(103L, third.assigneeId());
        assertEquals(7L, third.compId(), "同实例复用同一租户");
    }

    @Test
    void emptySnapshotBuildsNothing() {
        var events = FlowStaticSupport.buildCancelEvents(List.<SysFlowTaskEntity>of(), new HashMap<>(), null);

        assertTrue(events.isEmpty(), "无待办快照时不产生事件（重复取消不重发）");
    }

    /**
     * 待办任务构造
     *
     * @param id         任务ID
     * @param instanceId 实例ID
     * @param nodeName   节点名称
     * @param assigneeId 办理人ID
     * @return 待办任务
     */
    private static SysFlowTaskEntity task(long id, long instanceId, String nodeName, long assigneeId) {
        var task = new SysFlowTaskEntity();
        task.setId(id);
        task.setInstanceId(instanceId);
        task.setNodeName(nodeName);
        task.setAssigneeId(assigneeId);
        task.setState(FlowConst.TASK_PENDING);
        return task;
    }
}
