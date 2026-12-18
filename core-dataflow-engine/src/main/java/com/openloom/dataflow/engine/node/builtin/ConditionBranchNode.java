package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.DfEdgeSpec;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.node.EdgeRouter;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;
import org.noear.solon.expression.snel.SnEL;

import java.util.List;
import java.util.Map;

/**
 * 条件分支节点：输出锚点可复用，每条出线各自配置条件（SnEL 表达式，基于上下文变量求值），
 * 运行时整体选一路——按出边顺序首个条件为真的线命中；都不为真时走默认线，其余线路本次跳过。
 * <p>必须恰好配置 1 条默认线（保存期校验）。</p>
 *
 * @since 0.0.1
 */
@Component
public class ConditionBranchNode implements EdgeRouter {
    /**
     * 节点类型标识
     */
    public static final String TYPE = "builtin:conditionBranch";
    /**
     * 出边属性：条件表达式（SnEL，基于上下文变量求值）
     */
    private static final String PROP_CONDITION = "condition";
    /**
     * 出边属性：是否默认线
     */
    private static final String PROP_DEFAULT = "default";

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String displayName() {
        return "条件分支";
    }

    @Override
    public String group() {
        return "flow";
    }

    @Override
    public String description() {
        return "输出锚点可连多条线，每条线配置条件（SnEL 表达式），运行期整体选一路；"
                + "必须指定一条默认线（全部条件不满足时走默认线）";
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

    /**
     * 选路：按出边顺序评估非默认线条件，首个为真命中；都未命中返回默认线
     *
     * @param ctx      节点上下文
     * @param outEdges 出边清单
     * @return 命中的边ID
     */
    @Override
    public String route(NodeContext ctx, List<DfEdgeSpec> outEdges) {
        String defaultEdgeId = null;
        for (DfEdgeSpec edge : outEdges) {
            Map<String, Object> edgeProps = edge.getProperties() == null ? Map.of() : edge.getProperties();
            if (Boolean.TRUE.equals(edgeProps.get(PROP_DEFAULT))) {
                if (defaultEdgeId == null) {
                    defaultEdgeId = edge.getId();
                }
                continue;
            }
            if (matches(ctx, edgeProps.get(PROP_CONDITION))) {
                return edge.getId();
            }
        }
        if (defaultEdgeId == null) {
            throw new BusinessException("节点[" + ctx.nodeName() + "]未指定默认连线");
        }
        return defaultEdgeId;
    }

    /**
     * 求值单条边的条件
     *
     * @param ctx         节点上下文
     * @param condition   条件表达式
     * @return 为真返回 true（空条件视为不命中）
     */
    private boolean matches(NodeContext ctx, Object condition) {
        if (condition == null || String.valueOf(condition).isBlank()) {
            return false;
        }
        String expression = String.valueOf(condition).trim();
        Object value;
        try {
            value = SnEL.eval(expression, ctx.evalVars());
        } catch (RuntimeException e) {
            throw new BusinessException("节点[" + ctx.nodeName() + "]条件表达式求值失败[" + expression + "]："
                    + e.getMessage());
        }
        return Boolean.TRUE.equals(value);
    }
}
