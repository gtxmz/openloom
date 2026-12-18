package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowNodeProps;

import java.util.Set;

/**
 * 逐级审批链判定：纯函数、无容器依赖，供引擎续轮决策与单测直接调用。
 * 判定顺序：达到目标等级 &gt; 无可用上级（到顶）&gt; 命中环 &gt; 超过轮次上限 &gt; 继续转交
 */
final class FlowLevelChain {

    private FlowLevelChain() {
    }

    /**
     * 链判定结果
     */
    enum Decision {
        /** 转交下一级上级（本轮已完成，生成下一轮待办） */
        CONTINUE,
        /** 当前审批人等级已达到目标等级：本轮审批完成后节点结束 */
        STOP_THRESHOLD,
        /** 无可用上级（到顶）：本轮审批完成后节点结束 */
        STOP_TOP,
        /** 下一审批人已在本链审批过（含自指）：本轮审批完成后节点结束 */
        STOP_CYCLE,
        /** 转交轮次达到上限：本轮审批完成后节点结束 */
        STOP_MAX_ROUNDS
    }

    /**
     * 节点是否启用逐级审批（来源须为上级，且开关显式开启）
     *
     * @param props 人工节点属性（可为null）
     * @return true=启用逐级审批
     */
    static boolean enabled(FlowNodeProps.Manual props) {
        return props != null
                && FlowConst.ASSIGNEE_TYPE_LEVEL.equals(props.getAssigneeType())
                && Boolean.TRUE.equals(props.getLevelAscend());
    }

    /**
     * 目标等级：未配置、0、负数一律按 0 处理（开启但未配置阈值时等价单级，首轮即结束）
     *
     * @param props 人工节点属性（可为null）
     * @return 目标等级（≥0）
     */
    static int threshold(FlowNodeProps.Manual props) {
        var value = props == null ? null : props.getLevelAscendThreshold();
        return value == null || value <= 0 ? 0 : value;
    }

    /**
     * 判定本轮审批完成后如何继续
     *
     * @param props              人工节点属性
     * @param currentLevel       当前审批人等级
     * @param nextApproverId     可用上级用户ID（无可用上级为null）
     * @param approvedAssignees  本链段已审批通过的用户ID集合（含当前审批人）
     * @param rounds             本链段已产生的轮次数（含当前轮）
     * @return 判定结果
     */
    static Decision decide(FlowNodeProps.Manual props, int currentLevel, Long nextApproverId,
                           Set<Long> approvedAssignees, int rounds) {
        if (currentLevel >= threshold(props)) {
            return Decision.STOP_THRESHOLD;
        }
        if (nextApproverId == null) {
            return Decision.STOP_TOP;
        }
        if (approvedAssignees != null && approvedAssignees.contains(nextApproverId)) {
            return Decision.STOP_CYCLE;
        }
        if (rounds >= FlowConst.LEVEL_CHAIN_MAX_ROUNDS) {
            return Decision.STOP_MAX_ROUNDS;
        }
        return Decision.CONTINUE;
    }
}
