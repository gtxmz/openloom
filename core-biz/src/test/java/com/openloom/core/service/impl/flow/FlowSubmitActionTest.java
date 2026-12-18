package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 提交记录动作判定的钉子：意见时间线「提交」与「重新提交」的区分口径。
 *
 * <p>钉住的是「只有退回/强制跳转回起点产生的重提交待办才算重新提交」：草稿首次提交与
 * hold 发起（令牌停在开始节点、发起人自持待办）的首次提交都属于第一次正式提交，
 * 时间线上必须显示「提交」——否则同一次打包提交会出现「发起 + 重新提交」两条留痕。</p>
 */
class FlowSubmitActionTest {

    @Test
    void draftFirstSubmitRecordsSubmitFirst() {
        assertEquals(FlowConst.ACTION_SUBMIT_FIRST,
                FlowStaticSupport.submitAction(true, FlowConst.KIND_NORMAL), "草稿首次提交记「提交」");
    }

    @Test
    void holdFirstSubmitRecordsSubmitFirst() {
        assertEquals(FlowConst.ACTION_SUBMIT_FIRST,
                FlowStaticSupport.submitAction(false, FlowConst.KIND_NORMAL), "hold 发起首次提交记「提交」");
        assertEquals(FlowConst.ACTION_SUBMIT_FIRST,
                FlowStaticSupport.submitAction(false, null), "待办类型缺失按首次提交处理");
    }

    @Test
    void rejectedResubmitRecordsSubmit() {
        assertEquals(FlowConst.ACTION_SUBMIT,
                FlowStaticSupport.submitAction(false, FlowConst.KIND_RESUBMIT), "退回后重提交记「重新提交」");
    }
}
