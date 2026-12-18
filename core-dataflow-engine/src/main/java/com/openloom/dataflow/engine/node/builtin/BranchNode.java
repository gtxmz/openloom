package com.openloom.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.util.List;

/**
 * 分支节点：把同一份上游数据复制给全部下游（纯扇出，不按条件选路）。
 * <p>输出锚点可复用：连几条下游就由引擎把同一输出按边广播成多个独立视图，
 * 各路下游独立迭代、共享滑窗并按最慢分支背压。需要「只走一条线」时用条件分支节点。</p>
 *
 * @since 0.0.1
 */
@Component
public class BranchNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:branch";
    }

    @Override
    public String displayName() {
        return "分支";
    }

    @Override
    public String group() {
        return "process";
    }

    @Override
    public String description() {
        return "把同一份数据复制给全部下游（输出锚点可连多条线，无条件扇出）；"
                + "整体按最慢分支背压，共享滑窗受物化预算约束";
    }

    @Override
    public int inputArity() {
        return 1;
    }

    @Override
    public int outputArity() {
        return 1;
    }

    @Override
    public boolean reusableOutputs() {
        return true;
    }

    @Override
    public boolean memResident() {
        return false;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of();
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        return new DataSet[]{inputs.getFirst()};
    }
}
