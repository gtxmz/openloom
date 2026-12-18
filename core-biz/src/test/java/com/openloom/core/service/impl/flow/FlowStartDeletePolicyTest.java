package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.service.bizData.IBizDataService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 开始节点删除策略（deletePolicy）的判定矩阵与归一化。
 *
 * <p>{@link FlowStaticSupport#canCancelInstance} 是前后端同源的唯一判定：前端按钮显隐与后端
 * cancelDraft 断言都按这张表走，任一档错位都会表现为「按钮有但提交被拒」或「按钮没有但接口可删」。</p>
 *
 * <ul>
 * <li>always：DRAFT 可删、REJECTED 可删；</li>
 * <li>draftOnly（缺省/非法值）：DRAFT 可删、REJECTED 不可删；</li>
 * <li>never：两态都不可删；</li>
 * <li>非 DRAFT/REJECTED 状态恒不可删（运行中、已通过、已作废等都不在删除入口范围内）。</li>
 * </ul>
 */
class FlowStartDeletePolicyTest {

    @Test
    void deletePolicyMatrix() {
        assertTrue(FlowStaticSupport.canCancelInstance(FlowConst.DELETE_POLICY_ALWAYS, FlowConst.STATE_DRAFT));
        assertTrue(FlowStaticSupport.canCancelInstance(FlowConst.DELETE_POLICY_ALWAYS, FlowConst.STATE_REJECTED),
                "always 档：退回后仍可删除，删除会清空流程痕迹与未生效修改");
        assertTrue(FlowStaticSupport.canCancelInstance(FlowConst.DELETE_POLICY_DRAFT_ONLY, FlowConst.STATE_DRAFT));
        assertFalse(FlowStaticSupport.canCancelInstance(FlowConst.DELETE_POLICY_DRAFT_ONLY, FlowConst.STATE_REJECTED),
                "默认档：退回后不可删");
        assertFalse(FlowStaticSupport.canCancelInstance(FlowConst.DELETE_POLICY_NEVER, FlowConst.STATE_DRAFT),
                "never 档同样约束草稿：发起人只能继续提交，或由管理员强制结束");
        assertFalse(FlowStaticSupport.canCancelInstance(FlowConst.DELETE_POLICY_NEVER, FlowConst.STATE_REJECTED));
    }

    @Test
    void nonDeletableStatesAlwaysDenied() {
        for (var policy : FlowConst.DELETE_POLICIES) {
            for (var state : List.of(FlowConst.STATE_RUNNING, FlowConst.STATE_APPROVED, FlowConst.STATE_VOIDED,
                    FlowConst.STATE_FAILED, FlowConst.STATE_FORCE_FINISHED)) {
                assertFalse(FlowStaticSupport.canCancelInstance(policy, state), policy + " 在 " + state + " 态不可删");
            }
            assertFalse(FlowStaticSupport.canCancelInstance(policy, null), policy + " 状态缺失时保守拒绝");
        }
    }

    @Test
    void missingOrIllegalPolicyFallsBackToDraftOnly() {
        for (var raw : Arrays.asList(null, "", "ALWAYS", "draft_only", "always ", "unknown")) {
            assertEquals(FlowConst.DELETE_POLICY_DRAFT_ONLY, FlowConst.normalizeDeletePolicy(raw),
                    "缺省与非法值统一按「退回后不可删」处理：" + raw);
        }
        for (var legal : FlowConst.DELETE_POLICIES) {
            assertEquals(legal, FlowConst.normalizeDeletePolicy(legal), "合法值原样保留");
        }
        //非法值走默认档的实际效果：草稿可删、退回态不可删（存量流程零迁移的行为保证）
        assertTrue(FlowStaticSupport.canCancelInstance("bogus", FlowConst.STATE_DRAFT));
        assertFalse(FlowStaticSupport.canCancelInstance("bogus", FlowConst.STATE_REJECTED));
        assertFalse(FlowStaticSupport.canCancelInstance(null, FlowConst.STATE_REJECTED), "存量流程无该配置键");
    }

    @Test
    void deleteDataOnCancelTruthTable() {
        var created = IBizDataService.CancelChannel.CREATED;
        var on = new FlowNodeProps.Start();
        on.setDeleteDataOnCancel(true);
        var off = new FlowNodeProps.Start();
        off.setDeleteDataOnCancel(false);
        var absent = new FlowNodeProps.Start();
        assertTrue(FlowStaticSupport.keepsBizDataOnCancel(off, created), "显式关闭且新增数据已入库：保留业务行");
        assertFalse(FlowStaticSupport.keepsBizDataOnCancel(on, created), "开关开启：维持原有删行行为");
        assertFalse(FlowStaticSupport.keepsBizDataOnCancel(absent, created),
                "缺键（存量流程）视为开启，行为零迁移");
        assertFalse(FlowStaticSupport.keepsBizDataOnCancel(null, created), "开始节点属性缺失按开启处理");
        for (var channel : List.of(IBizDataService.CancelChannel.DRAFT, IBizDataService.CancelChannel.DELETE,
                IBizDataService.CancelChannel.EDIT)) {
            assertFalse(FlowStaticSupport.keepsBizDataOnCancel(off, channel),
                    channel + " 渠道本就不删业务行，开关不改变原有清理行为");
        }
    }
}
