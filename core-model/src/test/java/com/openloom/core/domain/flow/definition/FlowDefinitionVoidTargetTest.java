package com.openloom.core.domain.flow.definition;

import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 「直连作废节点」查找（{@link FlowDefinition#directVoidTarget}）测试。
 *
 * <p>人工节点手动作废时不执行令牌沿边推进，须由该查找定位作废节点并补节点执行记录，
 * 流程图才能显示「人工节点 → 作废节点」的已走路径（作废节点到达、连线高亮）。
 * 口径必须与设计器一致：作废权限由「人工节点直连作废节点的边」自动联动
 * （useWorkflow.ts 的 edge:add/delete），故查找只认直连正向出边。三个方向都要钉住：</p>
 * <ol>
 * <li><b>普通出边与作废出边并存必须命中作废节点</b>——人工节点的正常审批路径与作废路径并存是常态；</li>
 * <li><b>无作废出边必须返回null</b>——调用方据此跳过补留痕（历史异常数据兜底），不得误标无关节点；</li>
 * <li><b>驳回线不参与查找</b>——驳回线仅设计器展示用，引擎正向推进忽略，指向作废节点时同样不命中。</li>
 * </ol>
 */
class FlowDefinitionVoidTargetTest {

    /**
     * 解析流程定义 JSON（与引擎同一解析路径）
     *
     * @param json 流程定义 JSON
     * @return 流程定义对象
     */
    private static FlowDefinition def(String json) {
        return JsonUtils.deserialize(json, FlowDefinition.class);
    }

    @Test
    void directVoidEdgeIsFound() {
        var d = def("""
                {"nodes":[
                  {"id":"n1","type":"manual","name":"审批"},
                  {"id":"v1","type":"void","name":"作废"}],
                 "edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"v1"}]}""");
        var target = d.directVoidTarget("n1");
        assertEquals("v1", target.getId());
        assertEquals("作废", target.getName());
    }

    @Test
    void multipleOutEdgesFindVoidTarget() {
        var d = def("""
                {"nodes":[
                  {"id":"n1","type":"manual","name":"审批"},
                  {"id":"n2","type":"manual","name":"复核"},
                  {"id":"v1","type":"void","name":"作废"}],
                 "edges":[
                  {"id":"e1","sourceNodeId":"n1","targetNodeId":"n2"},
                  {"id":"e2","sourceNodeId":"n1","targetNodeId":"v1"}]}""");
        assertEquals("v1", d.directVoidTarget("n1").getId(), "审批路径与作废路径并存时必须命中作废节点");
    }

    @Test
    void noVoidOutEdgeReturnsNull() {
        var d = def("""
                {"nodes":[
                  {"id":"n1","type":"manual","name":"审批"},
                  {"id":"n2","type":"manual","name":"复核"}],
                 "edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"n2"}]}""");
        assertNull(d.directVoidTarget("n1"));
        assertNull(d.directVoidTarget("unknown"), "不存在的节点无出边，同样返回null");
    }

    @Test
    void rejectEdgeToVoidIsIgnored() {
        //连接到作废节点的线不允许设为驳回线（设计器校验），域方法层面同样钉住：驳回线不参与正向查找
        var d = def("""
                {"nodes":[
                  {"id":"n1","type":"manual","name":"审批"},
                  {"id":"v1","type":"void","name":"作废"}],
                 "edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"v1","isReject":true}]}""");
        assertNull(d.directVoidTarget("n1"));
    }
}
