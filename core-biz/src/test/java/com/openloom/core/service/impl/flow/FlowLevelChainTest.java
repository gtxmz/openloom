package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 逐级审批链判定测试：纯函数（不依赖容器与数据库），钉住「达标/到顶/环/轮次上限」的判定优先级与单级兼容行为
 */
class FlowLevelChainTest {

    @Test
    void disabledKeepsSingleLevelBehavior() {
        assertFalse(FlowLevelChain.enabled(props("level", false, 3)), "开关关闭时保持现有单级行为");
        assertFalse(FlowLevelChain.enabled(props("custom", true, 3)), "来源非上级时开关不生效");
        assertFalse(FlowLevelChain.enabled(null), "节点属性缺失时不启用");
    }

    @Test
    void thresholdFallsBackToZero() {
        assertEquals(0, FlowLevelChain.threshold(props("level", true, null)), "未配置目标等级按0处理");
        assertEquals(0, FlowLevelChain.threshold(props("level", true, 0)), "0按未配置处理");
        assertEquals(0, FlowLevelChain.threshold(props("level", true, -2)), "负数按未配置处理");
        assertEquals(3, FlowLevelChain.threshold(props("level", true, 3)));
    }

    @Test
    void belowThresholdContinuesToParent() {
        assertEquals(FlowLevelChain.Decision.CONTINUE,
                FlowLevelChain.decide(props("level", true, 3), 1, 3000L, Set.of(2000L), 1),
                "未达目标等级且有可用上级时转交下一级");
    }

    @Test
    void reachingThresholdStopsEvenWithoutParent() {
        var props = props("level", true, 3);
        assertEquals(FlowLevelChain.Decision.STOP_THRESHOLD,
                FlowLevelChain.decide(props, 3, null, Set.of(2000L), 1), "恰好等于目标等级即结束（达标者本人参与审批）");
        assertEquals(FlowLevelChain.Decision.STOP_THRESHOLD,
                FlowLevelChain.decide(props, 5, 3000L, Set.of(2000L), 1), "达标优先于继续转交");
    }

    @Test
    void noParentStopsAtTop() {
        assertEquals(FlowLevelChain.Decision.STOP_TOP,
                FlowLevelChain.decide(props("level", true, 3), 0, null, Set.of(2000L), 1),
                "无可用上级（到顶）时当级审批后结束");
    }

    @Test
    void cycleStopsWhenParentAlreadyApproved() {
        var props = props("level", true, 3);
        assertEquals(FlowLevelChain.Decision.STOP_CYCLE,
                FlowLevelChain.decide(props, 0, 2000L, Set.of(2000L, 3000L), 2), "A→B→A：下一级已审过，按环结束");
        assertEquals(FlowLevelChain.Decision.STOP_CYCLE,
                FlowLevelChain.decide(props, 0, 3000L, Set.of(3000L), 1), "上级指向本人同属环");
    }

    @Test
    void roundLimitStopsChain() {
        assertEquals(FlowLevelChain.Decision.STOP_MAX_ROUNDS,
                FlowLevelChain.decide(props("level", true, 3), 0, 9000L, Set.of(1000L),
                        FlowConst.LEVEL_CHAIN_MAX_ROUNDS),
                "转交轮次达到上限后结束，避免上级配置异常导致无限续轮");
    }

    @Test
    void zeroThresholdStopsAfterFirstRound() {
        assertEquals(FlowLevelChain.Decision.STOP_THRESHOLD,
                FlowLevelChain.decide(props("level", true, null), 0, 9000L, Set.of(1000L), 1),
                "开启但未配置目标等级时首轮即结束，等价仅直属上级一人审批");
    }

    /**
     * 构造人工节点属性
     *
     * @param assigneeType 审批人来源
     * @param ascend       逐级审批开关
     * @param threshold    目标等级
     * @return 人工节点属性
     */
    private static FlowNodeProps.Manual props(String assigneeType, boolean ascend, Integer threshold) {
        var props = new FlowNodeProps.Manual();
        props.setAssigneeType(assigneeType);
        props.setLevelAscend(ascend);
        props.setLevelAscendThreshold(threshold);
        return props;
    }
}
