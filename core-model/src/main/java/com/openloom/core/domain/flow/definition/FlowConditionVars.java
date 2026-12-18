package com.openloom.core.domain.flow.definition;

import com.openloom.core.domain.flow.SysFlowInstanceEntity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 条件节点求值上下文中的流程变量：按命名空间注入 operator（上一动作人）/initiator（发起人）/instance（流程实例）。
 * 三个命名空间在求值上下文中恒存在，内部值为 null 时表达式按 SnEL 语义安全降级（比较为 false）。
 * 账号与角色编码用于人员ID不可手写的场景：{@code initiator.account == 'zhangsan'}、
 * {@code '编码' IN initiator.roleCodes}。
 * <p>前端候选清单见 openloom-framework 的 WorkflowEditor/panels/conditionExpression.ts（FLOW_VARIABLE_FIELDS），
 * 增删字段必须同步两处。</p>
 */
public final class FlowConditionVars {

    /**
     * 上一动作人命名空间（首个到达的节点=发起人）
     */
    public static final String OPERATOR = "operator";
    /**
     * 发起人命名空间
     */
    public static final String INITIATOR = "initiator";
    /**
     * 流程实例命名空间
     */
    public static final String INSTANCE = "instance";

    /**
     * 用户ID
     */
    public static final String ID = "id";
    /**
     * 账号（租户内唯一，可直接手写）
     */
    public static final String ACCOUNT = "account";
    /**
     * 角色编码集合（人员直连 + 岗位关联 + 全局角色，仅启用角色）
     */
    public static final String ROLE_CODES = "roleCodes";
    /**
     * 审批等级（数值越大级别越高，未维护=0）
     */
    public static final String GRADE = "grade";
    /**
     * 上级用户ID（为空表示已到顶）
     */
    public static final String SUPERIOR_ID = "superiorId";
    /**
     * 业务数据ID
     */
    public static final String DATA_ID = "dataId";
    /**
     * 业务模型ID
     */
    public static final String MODEL_ID = "modelId";
    /**
     * 实例状态
     */
    public static final String STATE = "state";
    /**
     * 实例标题
     */
    public static final String TITLE = "title";

    private FlowConditionVars() {
    }

    /**
     * 组装流程变量（命名空间对象恒存在，值为 null 时由求值表达式自行降级）。
     * actor 为空时按「发起阶段」回落为发起人档案（不推断上级，与历史口径一致）；
     * instance 为空时（发起前探测）注入空实例命名空间，instance.* 按 null 降级。
     *
     * @param instance  流程实例（可为null=发起前探测）
     * @param actor     上一动作人档案（可为null=发起阶段回落发起人）
     * @param initiator 发起人档案（不为null）
     * @return 变量映射（key=命名空间）
     */
    public static Map<String, Object> of(SysFlowInstanceEntity instance, UserProfile actor, UserProfile initiator) {
        var fallbackToInitiator = actor == null;
        var effective = fallbackToInitiator ? initiator : actor;
        var vars = new LinkedHashMap<String, Object>();
        var operator = new LinkedHashMap<String, Object>();
        operator.put(ID, effective.id());
        operator.put(GRADE, effective.grade());
        //发起阶段没有上一动作人，不推断上级
        operator.put(SUPERIOR_ID, fallbackToInitiator ? null : effective.superiorId());
        operator.put(ACCOUNT, effective.account());
        operator.put(ROLE_CODES, roleCodesOf(effective));
        vars.put(OPERATOR, operator);
        var initiatorVars = new LinkedHashMap<String, Object>();
        initiatorVars.put(ID, initiator.id());
        initiatorVars.put(GRADE, initiator.grade());
        initiatorVars.put(ACCOUNT, initiator.account());
        initiatorVars.put(ROLE_CODES, roleCodesOf(initiator));
        vars.put(INITIATOR, initiatorVars);
        var flowInstance = new LinkedHashMap<String, Object>();
        if (instance != null) {
            flowInstance.put(ID, instance.getId());
            flowInstance.put(DATA_ID, instance.getDataId());
            flowInstance.put(MODEL_ID, instance.getModelId());
            flowInstance.put(STATE, instance.getState());
            flowInstance.put(TITLE, instance.getTitle());
        }
        vars.put(INSTANCE, flowInstance);
        return vars;
    }

    /**
     * 取角色编码集合：空值归一为空列表，保证 IN 运算符右值恒为集合（否则恒不命中）
     *
     * @param profile 用户档案
     * @return 角色编码集合（不为null）
     */
    private static List<String> roleCodesOf(UserProfile profile) {
        return profile.roleCodes() == null ? List.of() : profile.roleCodes();
    }

    /**
     * 条件求值用的用户档案快照（账号/等级/上级/角色编码一次查出，供条件求值与提交前探测复用）
     *
     * @param id         用户ID（用户不存在时保留入参原值）
     * @param grade      审批等级（未维护=0）
     * @param superiorId 上级用户ID（为空表示已到顶）
     * @param account    账号（用户不存在时为空）
     * @param roleCodes  角色编码集合（含全局角色、仅启用角色；无角色时为空集合）
     */
    public record UserProfile(Long id, int grade, Long superiorId, String account, List<String> roleCodes) {
    }
}
