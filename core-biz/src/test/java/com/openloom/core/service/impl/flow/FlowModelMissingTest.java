package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.FlowFormDataDTO;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.SysFlowTaskEntity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import com.openloom.core.service.impl.flow.FlowQueryService;

/**
 * 模型缺失降级返回（FlowQueryService.modelMissingDegraded）字段映射钉子 +
 * 在途实例状态常量（FlowConst.INSTANCE_ALIVE_STATES）存活口径钉子。
 *
 * <p>降级返回不解析流程定义，仅取实例与任务表冗余字段：这里把字段映射钉死，
 * 防后续改动丢字段（前端降级页依赖 modelId/dataId 回填路由、nodeName 展示）；
 * 常量钉死存活口径恰为进行中/已退回——终态守卫、子实例级联作废、删除模型防护三处共用，语义漂移=全链漂移。</p>
 */
class FlowModelMissingTest {

    @Test
    void degradedDtoCarriesInstanceAndTaskFields() throws Exception {
        var instance = new SysFlowInstanceEntity();
        instance.setId(9001L);
        instance.setTitle("采购申请-001");
        instance.setModelId(601L);
        instance.setDataId(7001L);
        instance.setBusinessId(88L);
        instance.setState(FlowConst.STATE_RUNNING);
        var task = new SysFlowTaskEntity();
        task.setNodeId("node1");
        task.setNodeName("部门审批");

        var dto = invokeModelMissingDegraded(instance, task);

        assertEquals(Boolean.TRUE, dto.getModelMissing(), "降级标记");
        assertEquals("task", dto.getMode());
        assertEquals(9001L, dto.getInstanceId());
        assertEquals("采购申请-001", dto.getTitle());
        assertEquals(601L, dto.getModelId());
        assertEquals(7001L, dto.getDataId());
        assertEquals(88L, dto.getBusinessId());
        assertEquals(FlowConst.STATE_RUNNING, dto.getState());
        assertEquals("node1", dto.getNodeId());
        assertEquals("部门审批", dto.getNodeName());
    }

    @Test
    void instanceAliveStatesAreExactlyRunningAndRejected() {
        //存活口径：进行中/已退回（退回后待重提交仍算在途）；三处守卫共用，防漂移
        assertEquals(List.of(FlowConst.STATE_RUNNING, FlowConst.STATE_REJECTED), FlowConst.INSTANCE_ALIVE_STATES);
    }

    /**
     * 反射调用私有静态方法 modelMissingDegraded（降级 DTO 组装）
     *
     * @param instance 流程实例
     * @param task     当前待办任务
     * @return 降级表单数据
     * @throws Exception 反射调用失败
     */
    private static FlowFormDataDTO invokeModelMissingDegraded(SysFlowInstanceEntity instance,
                                                              SysFlowTaskEntity task) throws Exception {
        var method = FlowQueryService.class.getDeclaredMethod("modelMissingDegraded",
                SysFlowInstanceEntity.class, SysFlowTaskEntity.class);
        method.setAccessible(true);
        return (FlowFormDataDTO) method.invoke(null, instance, task);
    }
}
