package com.openloom.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeScene;
import org.noear.solon.annotation.Component;

import java.util.List;
import java.util.Set;

/**
 * 循环项输入（内部节点）：把循环容器当前迭代的单行数据作为子流程的数据源。
 * <p>不出现在节点库：{@link #scenes()} 返回空集，任何场景的节点清单都不含它；
 * 由子流程执行器在子图无入边节点前自动插入并连线。</p>
 *
 * @since 0.0.1
 */
@Component
public class LoopItemNode implements NodeHandler {
    /**
     * 节点类型（内部保留）
     */
    public static final String TYPE = "builtin:loopItem";

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String displayName() {
        return "循环项";
    }

    @Override
    public String group() {
        return "internal";
    }

    @Override
    public String description() {
        return "内部节点：输出循环容器当前迭代的单行数据";
    }

    @Override
    public int inputArity() {
        return 0;
    }

    @Override
    public int outputArity() {
        return 1;
    }

    @Override
    public Set<NodeScene> scenes() {
        return Set.of();
    }

    @Override
    public boolean memResident() {
        return false;
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet item = ctx.nestedInput();
        if (item == null) {
            return new DataSet[]{DataSet.empty(List.of())};
        }
        ctx.reportRows(0, item.estimatedRows());
        return new DataSet[]{item};
    }
}
