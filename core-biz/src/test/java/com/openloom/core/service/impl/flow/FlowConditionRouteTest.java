package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.definition.FlowConditionVars;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 条件节点路由测试：纯静态方法级，覆盖流程变量注入、默认分支回落、探测宽松模式与推进深度守卫
 */
class FlowConditionRouteTest {

    @Test
    void flowVariablesRouteByOperatorGrade() {
        var props = condition(List.of(
                branch("c1", "等级达标", "operator.grade >= 3", "e1"),
                branch("c2", "兜底", "true", "e2")), null);
        var vars = FlowConditionVars.of(instance(), profile(2001L, 5, 3001L, null, List.of()),
                profile(1001L, 1, null, null, List.of()));
        assertEquals("e1", FlowStaticSupport.resolveConditionEdge(props, new HashMap<>(), vars, "条件", false),
                "注入 operator 命名空间后可按审批人等级路由");
    }

    @Test
    void topLevelCanRouteToEnd() {
        var props = condition(List.of(
                branch("c1", "到顶", "operator.superiorId == null", "e1")), "e2");
        var vars = FlowConditionVars.of(instance(), profile(2001L, 1, null, null, List.of()),
                profile(1001L, 0, null, null, List.of()));
        assertEquals("e1", FlowStaticSupport.resolveConditionEdge(props, new HashMap<>(), vars, "条件", false));
    }

    @Test
    void fallsBackToDefaultEdge() {
        var props = condition(List.of(
                branch("c1", "未达标", "operator.grade >= 3", "e1")), "e9");
        var vars = FlowConditionVars.of(instance(), profile(2001L, 1, 3001L, null, List.of()),
                profile(1001L, 0, null, null, List.of()));
        assertEquals("e9", FlowStaticSupport.resolveConditionEdge(props, new HashMap<>(), vars, "条件", false));
        assertNull(FlowStaticSupport.resolveConditionEdge(condition(List.of(), null), new HashMap<>(),
                vars, "条件", false), "无分支且未配置默认边时返回 null");
    }

    @Test
    void lenientSkipsInvalidBranch() {
        var props = condition(List.of(
                branch("bad", "非法", "data.get('x') != null", "e1"),
                branch("ok", "兜底", "true", "e2")), null);
        assertThrows(ArgumentException.class, () ->
                        FlowStaticSupport.resolveConditionEdge(props, new HashMap<>(), null, "条件", false),
                "运行期严格模式：表达式不安全时抛错并回滚本次操作");
        assertEquals("e2", FlowStaticSupport.resolveConditionEdge(props, new HashMap<>(), null, "条件", true),
                "探测期宽松模式：跳过异常分支，不阻断提交");
    }

    @Test
    void businessFieldWinsOverNamespace() {
        var props = condition(List.of(branch("c1", "业务字段", "operator == 'A'", "e1")), "e9");
        var row = new HashMap<String, Object>();
        row.put("operator", "A");
        var vars = FlowConditionVars.of(instance(), profile(2001L, 5, 3001L, null, List.of()),
                profile(1001L, 0, null, null, List.of()));
        assertEquals("e1", FlowStaticSupport.resolveConditionEdge(props, row, vars, "条件", false),
                "业务字段与命名空间同名时业务字段优先，存量表达式语义不变");
    }

    @Test
    void advanceDepthGuardRejectsOverLimit() {
        assertDoesNotThrow(() -> FlowStaticSupport.assertAdvanceDepth(FlowConst.FLOW_MAX_ADVANCE_HOPS));
        var ex = assertThrows(BusinessException.class,
                () -> FlowStaticSupport.assertAdvanceDepth(FlowConst.FLOW_MAX_ADVANCE_HOPS + 1));
        assertTrue(ex.getMessage().contains("疑似存在环路"), "超限提示需指出环路排查方向");
    }

    @Test
    void roleCodeRoutesByInitiatorRoles() {
        var props = condition(List.of(
                branch("c1", "组长", "'GROUP_LEADER' IN initiator.roleCodes", "e1")), "e9");
        var vars = FlowConditionVars.of(instance(), profile(2001L, 0, null, "member_b", List.of("STAFF")),
                profile(1001L, 0, null, "leader_a", List.of("STAFF", "GROUP_LEADER")));
        assertEquals("e1", FlowStaticSupport.resolveConditionEdge(props, new HashMap<>(), vars, "条件", false),
                "角色编码数组可直接作 IN 右值，按发起人角色路由");
    }

    @Test
    void accountRoutesByOperatorAccount() {
        var props = condition(List.of(
                branch("c1", "指定账号", "operator.account == 'zhangsan'", "e1")), "e9");
        var vars = FlowConditionVars.of(instance(), profile(2001L, 0, null, "zhangsan", List.of()),
                profile(1001L, 0, null, "lisi", List.of()));
        assertEquals("e1", FlowStaticSupport.resolveConditionEdge(props, new HashMap<>(), vars, "条件", false),
                "账号可直接手写比较，无需查人员ID");
    }

    /**
     * 构造用户档案快照
     *
     * @param id         用户ID
     * @param grade      审批等级
     * @param superiorId 上级用户ID
     * @param account    账号
     * @param roleCodes  角色编码集合
     * @return 用户档案
     */
    private static FlowConditionVars.UserProfile profile(Long id, int grade, Long superiorId, String account,
                                                         List<String> roleCodes) {
        return new FlowConditionVars.UserProfile(id, grade, superiorId, account, roleCodes);
    }

    private static FlowNodeProps.Condition condition(List<FlowNodeProps.Branch> branches, String defaultEdgeId) {
        var props = new FlowNodeProps.Condition();
        props.setConditions(branches);
        props.setDefaultEdgeId(defaultEdgeId);
        return props;
    }

    private static FlowNodeProps.Branch branch(String id, String label, String expression, String edgeId) {
        var branch = new FlowNodeProps.Branch();
        branch.setId(id);
        branch.setLabel(label);
        branch.setExpression(expression);
        branch.setEdgeId(edgeId);
        return branch;
    }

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
}
