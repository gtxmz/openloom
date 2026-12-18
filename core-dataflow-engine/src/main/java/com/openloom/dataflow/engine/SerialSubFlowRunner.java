package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.node.EdgeRouter;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeRegistry;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 循环子流程串行执行器：把子图按拓扑序在当前线程逐节点执行，不建连线通道、不起虚拟线程、不等完成闩。
 * <p>循环容器每次迭代只处理一行数据，子图内并发没有任何收益，而推模型调度（作用域 + 通道 + 每节点虚拟线程
 * + 完成闩 + 汇总）的固定开销远大于节点自身工作，串行执行即为等价且更省的调度形态。</p>
 * <p>与推模型一致的语义：</p>
 * <ul>
 *   <li>入边判定：全部入边被跳过则本节点跳过；部分入边被跳过且节点不可复用输入则整节点跳过；</li>
 *   <li>选路：选路节点只把命中边交给下游，其余出边按跳过传播；</li>
 *   <li>失败策略：ABORT 整体中止（抛业务异常）/ SKIP 向下游发布空流 / SKIP_BRANCH 下游整支跳过；</li>
 *   <li>写节点：仍按目标许可互斥（子流程跳过全局读写锁）；内存型节点输出仍整体物化并受预算约束；</li>
 *   <li>叶子节点：非预览时抽干，试运行按上限采样落盘；产物登记到运行上下文，迭代结束由调用方统一释放；</li>
 *   <li>取消：任一节点执行前检查，已取消即抛业务异常。</li>
 * </ul>
 * <p>与推模型的差异：子流程不产生节点终态（调用方只用失败与取消语义），也不做连线停滞告警；
 * 同一输出端口挂多条出边时先整体物化一次，各边各持一份只读视图（对应推模型把同一批推入多个队列）。</p>
 *
 * @since 0.0.1
 */
@Slf4j
final class SerialSubFlowRunner {

    /**
     * 试运行样例最大行数（与 {@link NodeRunner} 同口径）
     */
    private static final int SAMPLE_ROWS = 20;

    /**
     * 预编译节点（拓扑序；入边已按目标端口排序）
     */
    private final List<Node> nodes;
    /**
     * 子图节点ID集合（迭代结束释放产物用）
     */
    private final Set<String> nodeIds;
    /**
     * 失败策略（ABORT/SKIP/SKIP_BRANCH）
     */
    private final String failurePolicy;

    private SerialSubFlowRunner(List<Node> nodes, Set<String> nodeIds, String failurePolicy) {
        this.nodes = nodes;
        this.nodeIds = nodeIds;
        this.failurePolicy = failurePolicy;
    }

    /**
     * 按已编译计划预编译串行骨架（循环容器进入迭代前调用一次，全部迭代复用）
     *
     * @param plan     子图执行计划
     * @param registry 节点注册表
     * @return 串行执行器
     */
    static SerialSubFlowRunner of(DataFlowEngine.Plan plan, NodeRegistry registry) {
        List<Node> nodes = new ArrayList<>();
        for (List<DfNodeSpec> layer : plan.layers()) {
            List<DfNodeSpec> sorted = new ArrayList<>(layer);
            sorted.sort(Comparator.comparing(DfNodeSpec::getId));
            for (DfNodeSpec spec : sorted) {
                NodeHandler handler = registry.get(spec.getType());
                List<DfEdgeSpec> inEdges = new ArrayList<>(plan.incoming().getOrDefault(spec.getId(), List.of()));
                inEdges.sort(Comparator.comparingInt(DfEdgeSpec::targetPortOrDefault));
                String name = spec.getName() == null || spec.getName().isBlank()
                        ? handler.displayName() : spec.getName();
                nodes.add(new Node(spec.getId(), spec.getType(), name, handler,
                        spec.getProperties() == null ? Map.of() : spec.getProperties(),
                        List.copyOf(inEdges), plan.outgoing().getOrDefault(spec.getId(), List.of())));
            }
        }
        Set<String> nodeIds = new LinkedHashSet<>();
        for (Node node : nodes) {
            nodeIds.add(node.id());
        }
        String policy = plan.failurePolicy() == null ? "ABORT" : plan.failurePolicy().trim().toUpperCase();
        return new SerialSubFlowRunner(List.copyOf(nodes), Set.copyOf(nodeIds), policy);
    }

    /**
     * 子图节点ID集合
     *
     * @return 节点ID集合
     */
    Set<String> nodeIds() {
        return nodeIds;
    }

    /**
     * 执行一次迭代（绑定线程级迭代上下文，执行完毕恢复进入前的值）
     *
     * @param engine      执行引擎（写节点票据）
     * @param flow        运行上下文
     * @param depth       子流程嵌套深度
     * @param nestedInput 当前迭代输入数据集（可空）
     * @param iteration   循环迭代上下文（可空）
     * @throws BusinessException 节点失败（ABORT 策略）或运行已取消
     */
    void execute(DataFlowEngine engine, DataFlowContext flow, int depth, DataSet nestedInput,
                 DataFlowContext.LoopIteration iteration) {
        int previousDepth = flow.getNestedDepth();
        DataSet previousInput = flow.getNestedInput();
        DataFlowContext.LoopIteration previousIteration = flow.getLoopIteration();
        flow.setNestedDepth(depth);
        flow.setNestedInput(nestedInput);
        flow.setLoopIteration(iteration);
        try {
            injectPredefinedVars(flow);
            Map<String, EdgeData> edges = new HashMap<>();
            for (Node node : nodes) {
                if (flow.isCanceled()) {
                    throw new BusinessException("子流程执行已取消");
                }
                List<DataSet> inputs = liveInputs(node, edges);
                if (inputs == null) {
                    skipNode(node, edges);
                    continue;
                }
                runNode(engine, flow, node, inputs, edges);
            }
        } finally {
            flow.setNestedDepth(previousDepth);
            flow.setNestedInput(previousInput);
            flow.setLoopIteration(previousIteration);
        }
    }

    /**
     * 节点预定义变量注入（常量等节点；每次迭代按当前配置注入，语义与推模型一致）
     *
     * @param flow 运行上下文
     */
    private void injectPredefinedVars(DataFlowContext flow) {
        for (Node node : nodes) {
            Map<String, Object> vars = node.handler().predefinedVars(node.properties());
            if (vars == null || vars.isEmpty()) {
                continue;
            }
            for (Map.Entry<String, Object> entry : vars.entrySet()) {
                if (entry.getKey() == null || entry.getKey().isBlank()) {
                    continue;
                }
                flow.setVar(entry.getKey().trim(), entry.getValue());
            }
        }
    }

    /**
     * 判定入边并收集有效输入
     *
     * @param node  节点
     * @param edges 连线状态
     * @return 有效输入；本节点应跳过时为 null
     */
    private static List<DataSet> liveInputs(Node node, Map<String, EdgeData> edges) {
        List<DfEdgeSpec> inEdges = node.inEdges();
        List<DataSet> inputs = new ArrayList<>(inEdges.size());
        boolean allSkipped = !inEdges.isEmpty();
        for (DfEdgeSpec edge : inEdges) {
            EdgeData data = edges.get(edge.getId());
            if (data == null) {
                throw new IllegalStateException("连线通道未装配: " + edge.getId());
            }
            if (data.skipped()) {
                continue;
            }
            allSkipped = false;
            inputs.add(data.data());
        }
        if (allSkipped) {
            return null;
        }
        if (inputs.size() < inEdges.size() && !node.handler().reusableInputs()) {
            return null;
        }
        return inputs;
    }

    /**
     * 执行单个节点：选路 → 写票据 → handle → 产物登记 → 叶子抽干或出边分发
     *
     * @param engine 执行引擎
     * @param flow   运行上下文
     * @param node   节点
     * @param inputs 有效输入
     * @param edges  连线状态
     */
    private void runNode(DataFlowEngine engine, DataFlowContext flow, Node node, List<DataSet> inputs,
                         Map<String, EdgeData> edges) {
        NodeContext nodeCtx = flow.nodeContext(node.id(), node.name(), node.type(), node.properties(),
                !node.outEdges().isEmpty());
        DataFlowEngine.WriteTicket ticket = null;
        try {
            String selectedEdgeId = null;
            if (node.handler() instanceof EdgeRouter router && !node.outEdges().isEmpty()) {
                selectedEdgeId = router.route(nodeCtx, node.outEdges());
                String hitEdgeId = selectedEdgeId;
                if (hitEdgeId == null
                        || node.outEdges().stream().noneMatch(edge -> hitEdgeId.equals(edge.getId()))) {
                    throw new BusinessException("节点[" + node.name() + "]选路结果无效: " + selectedEdgeId);
                }
            }
            if (node.handler().write()) {
                // 子流程写节点与主图同一加锁规则（父节点不持票据，无锁升级）；等待同样受取消与超时约束
                ticket = engine.acquireWriteTicket(node.handler(), nodeCtx.properties(), nodeCtx);
            }
            DataSet[] outputs = node.handler().handle(nodeCtx, inputs);
            if (outputs == null) {
                outputs = new DataSet[0];
            }
            if (outputs.length != node.handler().outputArity()) {
                throw new BusinessException("节点[" + node.name() + "]输出数量应为 " + node.handler().outputArity()
                        + "，实际 " + outputs.length);
            }
            for (int i = 0; i < outputs.length; i++) {
                DataSet output = outputs[i] == null ? DataSet.empty(List.of()) : outputs[i];
                outputs[i] = node.handler().memResident()
                        ? intoSingleBatch(output, nodeCtx.budget(), node.name()) : output;
            }
            flow.putNodeResult(node.id(), Arrays.asList(outputs));
            if (node.outEdges().isEmpty()) {
                drainLeaf(outputs, nodeCtx, flow);
            } else {
                publish(node, outputs, selectedEdgeId, edges, flow);
            }
        } catch (Throwable e) {
            handleFailure(flow, node, e, edges);
        } finally {
            engine.releaseWriteTicket(ticket);
        }
    }

    /**
     * 节点失败收口：按失败策略处理出边，ABORT 直接中止本次迭代
     *
     * @param flow  运行上下文
     * @param node  失败节点
     * @param e     失败原因
     * @param edges 连线状态
     */
    private void handleFailure(DataFlowContext flow, Node node, Throwable e, Map<String, EdgeData> edges) {
        if (flow.isCanceled()) {
            throw new BusinessException("子流程执行已取消");
        }
        log.warn("数据流节点执行失败: {} ({})", node.name(), node.type(), e);
        if ("SKIP".equals(failurePolicy)) {
            for (DfEdgeSpec edge : node.outEdges()) {
                edges.put(edge.getId(), new EdgeData(DataSet.empty(List.of()), false));
            }
            return;
        }
        if ("SKIP_BRANCH".equals(failurePolicy)) {
            skipNode(node, edges);
            return;
        }
        throw new BusinessException("子流程节点[" + node.name() + "]执行失败：" + errorText(e));
    }

    /**
     * 节点跳过：全部出边按跳过传播
     *
     * @param node  节点
     * @param edges 连线状态
     */
    private static void skipNode(Node node, Map<String, EdgeData> edges) {
        for (DfEdgeSpec edge : node.outEdges()) {
            edges.put(edge.getId(), new EdgeData(null, true));
        }
    }

    /**
     * 出边分发：按端口归集出边，选路未命中的边按跳过传播，多目标共享同一份物化行
     *
     * @param node           节点
     * @param outputs        各端口输出
     * @param selectedEdgeId 选路命中边ID（非选路节点为 null）
     * @param edges          连线状态
     * @param flow           运行上下文
     */
    private static void publish(Node node, DataSet[] outputs, String selectedEdgeId,
                                Map<String, EdgeData> edges, DataFlowContext flow) {
        Map<Integer, List<DfEdgeSpec>> byPort = new LinkedHashMap<>();
        for (DfEdgeSpec edge : node.outEdges()) {
            byPort.computeIfAbsent(edge.sourcePortOrDefault(), key -> new ArrayList<>()).add(edge);
        }
        for (Map.Entry<Integer, List<DfEdgeSpec>> entry : byPort.entrySet()) {
            int port = entry.getKey();
            if (port < 0 || port >= outputs.length) {
                continue;
            }
            DataSet output = outputs[port];
            List<DfEdgeSpec> targets = new ArrayList<>();
            for (DfEdgeSpec edge : entry.getValue()) {
                if (selectedEdgeId != null && port == 0 && !edge.getId().equals(selectedEdgeId)) {
                    edges.put(edge.getId(), new EdgeData(null, true));
                } else {
                    targets.add(edge);
                }
            }
            if (targets.isEmpty()) {
                closeQuietly(output);
                releaseRows(flow, output);
                continue;
            }
            if (targets.size() == 1) {
                edges.put(targets.getFirst().getId(), new EdgeData(output, false));
                continue;
            }
            List<ColumnSchema> columns = output.columns();
            List<Row> rows = output.materializedRows();
            if (rows == null) {
                rows = Materializer.collect(output, flow.getBudget(), node.name());
            }
            closeQuietly(output);
            releaseRows(flow, output);
            for (DfEdgeSpec edge : targets) {
                edges.put(edge.getId(), new EdgeData(DataSet.whole(columns, rows), false));
            }
        }
        for (int i = 0; i < outputs.length; i++) {
            if (!byPort.containsKey(i)) {
                closeQuietly(outputs[i]);
                releaseRows(flow, outputs[i]);
            }
        }
    }

    /**
     * 内存型节点输出整体交付：整表物化为单批（受物化预算约束）
     *
     * @param output   输出数据集
     * @param budget   物化预算
     * @param nodeName 节点名称（异常定位用）
     * @return 整表单批数据集
     */
    private static DataSet intoSingleBatch(DataSet output, MaterializeBudget budget, String nodeName) {
        List<ColumnSchema> columns = output.columns();
        List<Row> rows = output.materializedRows();
        if (rows == null) {
            rows = Materializer.collect(output, budget, nodeName);
        }
        closeQuietly(output);
        output.releaseRows();
        return DataSet.whole(columns, rows);
    }

    /**
     * 叶子节点收尾：非预览时抽干并按试运行口径采样落盘
     *
     * @param outputs 节点输出
     * @param nodeCtx 节点上下文
     * @param flow    运行上下文
     */
    private static void drainLeaf(DataSet[] outputs, NodeContext nodeCtx, DataFlowContext flow) {
        if (outputs.length == 0 || flow.isPreview()) {
            return;
        }
        DataSet output = outputs[0];
        boolean sample = flow.isDryRun();
        List<Map<String, Object>> sampleRows = new ArrayList<>();
        List<ColumnSchema> columns = output.columns();
        Iterator<Row> iterator = BatchIterators.toRows(output);
        while (iterator.hasNext()) {
            Row row = iterator.next();
            if (sample && sampleRows.size() < SAMPLE_ROWS) {
                Map<String, Object> map = new LinkedHashMap<>();
                for (int i = 0; i < columns.size() && i < row.size(); i++) {
                    map.put(columns.get(i).name(), row.get(i));
                }
                sampleRows.add(map);
            }
        }
        if (sample && !sampleRows.isEmpty()) {
            try {
                nodeCtx.storeSample(JsonUtils.serialize(sampleRows));
            } catch (Exception e) {
                log.warn("数据流样例落盘失败: {}", nodeCtx.nodeId(), e);
            }
        }
        closeQuietly(output);
        releaseRows(flow, output);
    }

    /**
     * 释放行数据（预览模式保留可读，与 {@link NodeRunner} 同口径）
     *
     * @param flow    运行上下文
     * @param dataSet 数据集
     */
    private static void releaseRows(DataFlowContext flow, DataSet dataSet) {
        if (flow.isPreview()) {
            return;
        }
        try {
            dataSet.releaseRows();
        } catch (Exception ignored) {
            // 释放失败不影响收尾
        }
    }

    /**
     * 静默关闭数据集（释放失败不影响收尾）
     *
     * @param dataSet 数据集
     */
    private static void closeQuietly(DataSet dataSet) {
        try {
            dataSet.close();
        } catch (Exception ignored) {
            // 释放失败不影响收尾
        }
    }

    /**
     * 异常文本（空消息兜底类名）
     *
     * @param e 异常
     * @return 信息文本
     */
    private static String errorText(Throwable e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    /**
     * 预编译节点
     *
     * @param id         节点ID
     * @param type       节点类型
     * @param name       节点显示名
     * @param handler    节点处理器
     * @param properties 节点配置
     * @param inEdges    入边（按目标端口排序）
     * @param outEdges   出边（定义顺序）
     */
    private record Node(String id, String type, String name, NodeHandler handler,
                        Map<String, Object> properties, List<DfEdgeSpec> inEdges, List<DfEdgeSpec> outEdges) {
    }

    /**
     * 连线数据：有效输入数据集与是否被跳过
     *
     * @param data    输入数据集（跳过时为 null）
     * @param skipped 是否被跳过
     */
    private record EdgeData(DataSet data, boolean skipped) {
    }
}
