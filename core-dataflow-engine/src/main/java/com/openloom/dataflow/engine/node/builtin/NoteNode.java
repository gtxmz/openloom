package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.util.List;

/**
 * 备注说明：纯装饰节点，用于在画布上书写说明文字（富文本），不参与拓扑与执行。
 * <p>约束：0 入 0 出、不允许任何连线；引擎计划构建时整体剔除，校验器对其连线直接报错。</p>
 *
 * @since 0.0.1
 */
@Component
public class NoteNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:note";
    }

    @Override
    public String displayName() {
        return "备注说明";
    }

    @Override
    public String group() {
        return "other";
    }

    @Override
    public String description() {
        return "在画布上添加说明文字（富文本），仅用于展示，不参与执行，也不能连接任何连线";
    }

    @Override
    public int inputArity() {
        return 0;
    }

    @Override
    public int outputArity() {
        return 0;
    }

    @Override
    public boolean decorative() {
        return true;
    }

    @Override
    public boolean sink() {
        return false;
    }

    @Override
    public boolean dryRunnable() {
        return false;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(new PropertyField("content", "内容", "richtext", false, List.of(), null,
                "输入备注内容（仅文字与格式）", "备注说明不参与执行，仅作画布注释"));
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        throw new BusinessException("备注说明节点不参与执行");
    }
}
