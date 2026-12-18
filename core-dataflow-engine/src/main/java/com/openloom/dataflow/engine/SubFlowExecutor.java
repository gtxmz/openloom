package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.NodeRegistry;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.Map;
import java.util.Set;

/**
 * 子流程执行器（循环容器专用）：把当前迭代行作为子流程数据源，按拓扑序在当前线程串行执行子图。
 * <p>约定：</p>
 * <ul>
 *   <li>串行执行：子流程每次迭代只处理一行数据，并发无收益；节点按拓扑序在循环容器线程内依次执行，
 *       不建连线通道、不起虚拟线程、不等完成闩（见 {@link SerialSubFlowRunner}）；</li>
 *   <li>变量共享：子流程与父流程使用同一变量通道（条件循环靠子流程改变变量收敛）；</li>
 *   <li>锁：子流程写节点跳过全局读写锁，仅按目标许可互斥；</li>
 *   <li>深度：循环容器嵌套最多 {@link #maxDepth} 层，超出直接拒绝（顶层容器的子流程为第 1 次嵌套执行，
 *       故执行次数上限为 {@code maxDepth + 1}，与保存期校验口径一致）；</li>
 *   <li>输入：子图中无入边的节点自动接「循环项」内部节点的当前行数据（经线程级嵌套输入传递）；</li>
 *   <li>迭代上下文：当前行（item）与序号（index）经线程级迭代通道传给内部流程，属组件内部状态，
 *       不写入变量通道（运行记录的变量快照不含这两个键）；</li>
 *   <li>身份：沿用循环容器所在节点线程已绑定的触发身份，不重复回填也不清理。</li>
 * </ul>
 *
 * @since 0.0.1
 */
@Component
public class SubFlowExecutor {
    /**
     * 子流程最大嵌套深度
     */
    private final int maxDepth = 3;
    /**
     * 执行引擎（子流程执行）
     */
    @Inject
    private DataFlowEngine engine;
    /**
     * 节点注册表（识别子节点入边需求）
     */
    @Inject
    private NodeRegistry registry;

    /**
     * 循环子流程预编译计划：循环容器进入迭代前编译一次，各次迭代复用
     * （无需重复校验、拓扑排序、节点处理器查找与入边排序）
     */
    public static final class LoopPlan {
        /**
         * 子图节点ID集合（迭代结束清理产物用）
         */
        private final Set<String> nodeIds;
        /**
         * 预编译串行骨架
         */
        private final SerialSubFlowRunner runner;

        LoopPlan(Set<String> nodeIds, SerialSubFlowRunner runner) {
            this.nodeIds = nodeIds;
            this.runner = runner;
        }

        /**
         * 子图节点ID集合
         *
         * @return 节点ID集合
         */
        public Set<String> nodeIds() {
            return nodeIds;
        }
    }

    /**
     * 执行一次子流程迭代（定义未预编译时即时编译一次）
     *
     * @param subFlow       子流程定义（节点+连线+失败策略）
     * @param ctx           容器节点上下文（变量共享、取消与预算沿用）
     * @param item          当前迭代数据（单行集，可空）
     * @param iterationItem 当前迭代行（列名 → 值；脚本修改即容器输出，可空）
     * @param index         迭代序号（从 0 起）
     * @throws BusinessException 嵌套超限、子流程节点失败或运行取消
     */
    public void run(DfDefinition subFlow, NodeContext ctx, DataSet item, Map<String, Object> iterationItem, int index) {
        run(prepare(subFlow), ctx, item, iterationItem, index);
    }

    /**
     * 预编译循环子流程：增强子图、校验并编译串行骨架（每容器每次运行调用一次，供全部迭代复用）
     *
     * @param subFlow 子流程定义
     * @return 预编译计划
     * @throws BusinessException 子流程为空或定义不合法
     */
    public LoopPlan prepare(DfDefinition subFlow) {
        if (subFlow == null || subFlow.getNodes() == null || subFlow.getNodes().isEmpty()) {
            throw new BusinessException("循环容器的内部流程为空，请先编辑内部流程");
        }
        DfDefinition augmented = LoopSubFlowAugmenter.augment(subFlow, registry);
        SerialSubFlowRunner runner = SerialSubFlowRunner.of(engine.compile(augmented, true), registry);
        return new LoopPlan(runner.nodeIds(), runner);
    }

    /**
     * 执行一次子流程迭代（复用预编译骨架）
     *
     * @param plan          预编译计划
     * @param ctx           容器节点上下文（变量共享、取消与预算沿用）
     * @param item          当前迭代数据（单行集，可空）
     * @param iterationItem 当前迭代行（列名 → 值；脚本修改即容器输出，可空）
     * @param index         迭代序号（从 0 起）
     * @throws BusinessException 嵌套超限、子流程节点失败或运行取消
     */
    public void run(LoopPlan plan, NodeContext ctx, DataSet item, Map<String, Object> iterationItem, int index) {
        int level = ctx.nestedDepth() + 1;
        if (level > maxDepth + 1) {
            throw new BusinessException("循环容器嵌套超过 " + maxDepth + " 层上限，请拆分子流程");
        }
        DataFlowContext flow = ctx.flow();
        try {
            plan.runner.execute(engine, flow, level, item,
                    new DataFlowContext.LoopIteration(iterationItem, index));
        } finally {
            flow.releaseProducts(plan.nodeIds());
        }
    }
}
