package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.definition.FlowConditionVars;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 条件节点流程变量测试：钉住命名空间结构、字段清单快照、actor 回落语义与账号/角色编码注入。
 * <p>前端候选清单见 openloom-framework 的 WorkflowEditor/panels/conditionExpression.ts（FLOW_VARIABLE_FIELDS），
 * 调整字段时本用例与前端必须同步。</p>
 */
class FlowConditionVarsTest {

    @Test
    void threeNamespacesAlwaysPresent() {
        var vars = FlowConditionVars.of(instance(),
                profile(2001L, 2, 3001L, "operator_a", List.of("STAFF")),
                profile(1001L, 5, null, "initiator_a", List.of("GROUP_LEADER")));
        assertTrue(vars.containsKey(FlowConditionVars.OPERATOR));
        assertTrue(vars.containsKey(FlowConditionVars.INITIATOR));
        assertTrue(vars.containsKey(FlowConditionVars.INSTANCE));
        var operator = asMap(vars.get(FlowConditionVars.OPERATOR));
        assertEquals(2001L, operator.get(FlowConditionVars.ID));
        assertEquals(2, operator.get(FlowConditionVars.GRADE));
        assertEquals(3001L, operator.get(FlowConditionVars.SUPERIOR_ID));
        assertEquals("operator_a", operator.get(FlowConditionVars.ACCOUNT));
        assertEquals(List.of("STAFF"), operator.get(FlowConditionVars.ROLE_CODES));
        var initiator = asMap(vars.get(FlowConditionVars.INITIATOR));
        assertEquals(1001L, initiator.get(FlowConditionVars.ID));
        assertEquals(5, initiator.get(FlowConditionVars.GRADE));
        assertEquals("initiator_a", initiator.get(FlowConditionVars.ACCOUNT));
        assertEquals(List.of("GROUP_LEADER"), initiator.get(FlowConditionVars.ROLE_CODES));
        var flowInstance = asMap(vars.get(FlowConditionVars.INSTANCE));
        assertEquals(8000L, flowInstance.get(FlowConditionVars.ID));
        assertEquals(6001L, flowInstance.get(FlowConditionVars.DATA_ID));
        assertEquals(4001L, flowInstance.get(FlowConditionVars.MODEL_ID));
        assertEquals("RUNNING", flowInstance.get(FlowConditionVars.STATE));
        assertEquals("请假申请", flowInstance.get(FlowConditionVars.TITLE));
    }

    @Test
    void actorFallsBackToInitiator() {
        var vars = FlowConditionVars.of(instance(), null,
                profile(1001L, 5, 5001L, "initiator_a", List.of("GROUP_LEADER")));
        var operator = asMap(vars.get(FlowConditionVars.OPERATOR));
        assertEquals(1001L, operator.get(FlowConditionVars.ID), "发起阶段 operator 即发起人");
        assertEquals(5, operator.get(FlowConditionVars.GRADE), "等级取发起人等级");
        assertNull(operator.get(FlowConditionVars.SUPERIOR_ID), "发起阶段不推断上级");
        assertEquals("initiator_a", operator.get(FlowConditionVars.ACCOUNT), "账号同样回落发起人");
        assertEquals(List.of("GROUP_LEADER"), operator.get(FlowConditionVars.ROLE_CODES), "角色编码同样回落发起人");
    }

    @Test
    void nullValuesStillExposeKeys() {
        var instance = instance();
        instance.setDataId(null);
        instance.setTitle(null);
        var vars = FlowConditionVars.of(instance,
                profile(2001L, 0, null, null, null), profile(1001L, 0, null, null, null));
        var operator = asMap(vars.get(FlowConditionVars.OPERATOR));
        assertTrue(operator.containsKey(FlowConditionVars.SUPERIOR_ID), "上级为空表示已到顶，键必须存在");
        assertNull(operator.get(FlowConditionVars.SUPERIOR_ID));
        assertTrue(operator.containsKey(FlowConditionVars.ACCOUNT), "账号为空时键必须存在");
        assertEquals(List.of(), operator.get(FlowConditionVars.ROLE_CODES), "无角色时归一为空集合（IN 右值须为集合）");
        var flowInstance = asMap(vars.get(FlowConditionVars.INSTANCE));
        assertTrue(flowInstance.containsKey(FlowConditionVars.DATA_ID));
        assertTrue(flowInstance.containsKey(FlowConditionVars.TITLE));
    }

    @Test
    void fieldKeySnapshot() {
        var vars = FlowConditionVars.of(instance(), profile(2001L, 0, null, null, null),
                profile(1001L, 0, null, null, null));
        assertEquals(List.of("id", "grade", "superiorId", "account", "roleCodes"),
                List.copyOf(asMap(vars.get(FlowConditionVars.OPERATOR)).keySet()),
                "operator 字段清单（前端 FLOW_VARIABLE_FIELDS 需同步）");
        assertEquals(List.of("id", "grade", "account", "roleCodes"),
                List.copyOf(asMap(vars.get(FlowConditionVars.INITIATOR)).keySet()),
                "initiator 字段清单（前端 FLOW_VARIABLE_FIELDS 需同步）");
        assertEquals(List.of("id", "dataId", "modelId", "state", "title"),
                List.copyOf(asMap(vars.get(FlowConditionVars.INSTANCE)).keySet()),
                "instance 字段清单（前端 FLOW_VARIABLE_FIELDS 需同步）");
    }

    @Test
    void missingInstanceKeepsNamespace() {
        var vars = FlowConditionVars.of(null, profile(1001L, 0, null, "zhangsan", List.of()),
                profile(1001L, 0, null, "zhangsan", List.of()));
        assertTrue(vars.containsKey(FlowConditionVars.INSTANCE), "发起前探测无实例上下文，命名空间仍需存在");
        assertTrue(asMap(vars.get(FlowConditionVars.INSTANCE)).isEmpty());
    }

    /**
     * 构造用户档案快照
     *
     * @param id         用户ID
     * @param grade      审批等级
     * @param superiorId 上级用户ID
     * @param account    账号
     * @param roleCodes  角色编码集合（可为null）
     * @return 用户档案
     */
    private static FlowConditionVars.UserProfile profile(Long id, int grade, Long superiorId, String account,
                                                         List<String> roleCodes) {
        return new FlowConditionVars.UserProfile(id, grade, superiorId, account, roleCodes);
    }

    /**
     * 构造流程实例
     *
     * @return 实例（id=8000、发起人=1001、模型=4001、数据=6001、状态=RUNNING）
     */
    private static SysFlowInstanceEntity instance() {
        var instance = new SysFlowInstanceEntity();
        instance.setId(8000L);
        instance.setInitiatorId(1001L);
        instance.setModelId(4001L);
        instance.setDataId(6001L);
        instance.setState("RUNNING");
        instance.setTitle("请假申请");
        return instance;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }
}
