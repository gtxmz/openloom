package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.definition.FlowConditionVars;
import com.openloom.core.utils.ConditionExprValidator;
import org.junit.jupiter.api.Test;
import org.noear.solon.expression.snel.SnEL;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 条件分支表达式求值语义测试：钉住前端"条件分支编写说明与示例"所承诺的 SnEL 表达式行为。
 * <p>
 * 字段编码限定字母开头、字母/数字/下划线（BizDesignFieldConstants.FIELD_KEY_PATTERN），可直接作变量名；
 * 求值上下文 = 数据行字段平铺 + {@code data}（整行）；小数（DECIMAL→BigDecimal）可直接用比较运算符
 * （SnEL 内部按 double 比较）；命中判定见 {@link FlowStaticSupport#isConditionHit}（布尔 true 与字符串 "true"）。
 */
class ConditionExprSemanticsTest {

    @Test
    void integerFieldComparisonWorks() {
        assertTrue(hit("count > 0", ctx("count", 5)));
    }

    @Test
    void decimalFieldDirectComparisonWorks() {
        //小数字段（DECIMAL→BigDecimal）可直接用比较运算符（SnEL 按 doubleValue 比较）
        assertTrue(hit("amount > 100", ctx("amount", new BigDecimal("200"))));
        assertFalse(hit("amount > 100", ctx("amount", new BigDecimal("99.99"))));
    }

    @Test
    void dataMapAccessWorks() {
        assertTrue(hit("data.amount > 100", ctx("amount", new BigDecimal("200"))));
    }

    @Test
    void underscoreFieldWorks() {
        assertTrue(hit("order_no == 'A1'", ctx("order_no", "A1")));
    }

    @Test
    void nullFieldEqualityWorks() {
        assertTrue(hit("amount == null", ctx("amount", null)));
    }

    @Test
    void nullOrMissingFieldNumericComparisonIsFalse() {
        //null 与缺键参与数值比较均为 false（不抛异常），可直接写 amount > 100 而无需前置判空
        assertFalse(hit("amount > 5", ctx("amount", null)));
        assertFalse(hit("missing > 5", ctx("count", 5)));
        assertTrue(hit("missing == null", ctx("count", 5)));
    }

    @Test
    void logicOperatorsBothStylesWork() {
        var ctx = ctx("count", 5, "type", "A");
        assertTrue(hit("count > 0 && type == 'A'", ctx));
        assertTrue(hit("count > 0 AND type == 'A'", ctx));
        assertTrue(hit("count > 0 || count < 0", ctx));
        assertTrue(hit("!false", ctx));
    }

    @Test
    void groupedParenthesesWork() {
        assertTrue(hit("(count > 0) && (amount < 500)", ctx("count", 5, "amount", new BigDecimal("200"))));
    }

    @Test
    void inListWorks() {
        assertTrue(hit("type IN ['A', 'B']", ctx("type", "A")));
        assertFalse(hit("type IN ['A', 'B']", ctx("type", "C")));
    }

    @Test
    void ternaryWorks() {
        assertTrue(hit("count > 0 ? true : false", ctx("count", 5)));
    }

    @Test
    void stringTrueResultHits() {
        //字符串 "true"（忽略大小写）视为命中（与旧口径一致）
        assertTrue(hit("flag", ctx("flag", "true")));
        assertTrue(hit("flag", ctx("flag", "TRUE")));
        assertFalse(hit("flag", ctx("flag", "false")));
    }

    @Test
    void methodCallRejectedByValidator() {
        //方法调用无沙箱（可构造任意代码执行路径），校验器一律拒绝
        assertThrows(ArgumentException.class, () ->
                ConditionExprValidator.assertValid("amount.compareTo(new java.math.BigDecimal(\"100\")) > 0", "测试"));
        assertThrows(ArgumentException.class, () ->
                ConditionExprValidator.assertValid("data.get('amount') != null", "测试"));
    }

    @Test
    void syntaxErrorRejectedByValidator() {
        assertThrows(ArgumentException.class, () -> ConditionExprValidator.assertValid("count >", "测试"));
    }

    @Test
    void flowVariableNamespacesAreEvaluable() {
        //条件节点注入的流程变量（命名空间写法）：operator=上一动作人、initiator=发起人、instance=流程实例
        var evalCtx = ctx("initiatorId", 1001L);
        evalCtx.putAll(FlowConditionVars.of(instance(),
                profile(2001L, 5, 3001L, "operator_a", List.of("STAFF")),
                profile(1001L, 2, null, "leader_a", List.of("STAFF", "GROUP_LEADER"))));
        assertTrue(hit("operator.grade >= 3", evalCtx), "按审批人等级路由");
        assertTrue(hit("operator.grade > initiator.grade", evalCtx), "上一动作人与发起人等级可比较");
        assertTrue(hit("initiator.id == data.initiatorId", evalCtx), "命名空间属性可参与相等比较");
        assertTrue(hit("operator.superiorId != null", evalCtx));
        assertTrue(hit("instance.state == 'RUNNING'", evalCtx));
        assertTrue(hit("initiator.account == 'leader_a'", evalCtx), "账号可直接手写比较");
        assertTrue(hit("'GROUP_LEADER' IN initiator.roleCodes", evalCtx), "角色编码数组可作 IN 右值");
        assertTrue(hit("'STAFF' IN operator.roleCodes", evalCtx));
    }

    @Test
    void topLevelSuperiorIdIsNull() {
        var evalCtx = ctx();
        evalCtx.putAll(FlowConditionVars.of(instance(), profile(2001L, 1, null, null, List.of()),
                profile(1001L, 0, null, null, List.of())));
        assertTrue(hit("operator.superiorId == null", evalCtx), "上级为空表示已到顶，可直接用于结束分支");
        assertFalse(hit("operator.grade >= 3", evalCtx), "等级未达标时比较为 false");
    }

    @Test
    void emptyRoleCodesNeverMatches() {
        var evalCtx = ctx();
        evalCtx.putAll(FlowConditionVars.of(instance(), profile(2001L, 0, null, "u", List.of()),
                profile(1001L, 0, null, "v", List.of())));
        assertFalse(hit("'GROUP_LEADER' IN initiator.roleCodes", evalCtx),
                "无角色时右值为空集合，IN 命中为 false");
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

    /**
     * 构造流程实例（流程变量命名空间载体）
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

    /**
     * 在给定上下文下求值并判定是否命中（与引擎 enterCondition 的判定链路一致）
     *
     * @param expression 条件表达式
     * @param evalCtx    求值上下文（字段平铺 + data）
     * @return true=命中
     */
    private static boolean hit(String expression, Map<String, Object> evalCtx) {
        return FlowStaticSupport.isConditionHit(SnEL.eval(expression, evalCtx));
    }

    /**
     * 构造求值上下文：按"键1, 值1, 键2, 值2..."平铺字段，并注入 data=整行
     *
     * @param kv 键值对序列
     * @return 求值上下文
     */
    private static Map<String, Object> ctx(Object... kv) {
        var row = new HashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) {
            row.put((String) kv[i], kv[i + 1]);
        }
        var evalCtx = new HashMap<String, Object>(row);
        evalCtx.put("data", row);
        return evalCtx;
    }
}
