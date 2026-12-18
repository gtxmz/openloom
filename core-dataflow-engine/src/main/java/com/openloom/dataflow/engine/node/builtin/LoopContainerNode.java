package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.Batch;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.DfDefinition;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.StreamDataSet;
import com.openloom.dataflow.engine.SubFlowExecutor;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.expression.snel.SnEL;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * 循环容器：对上游数据逐行执行内部流程，每行把 {@code item}（当前行列值映射）与 {@code index}（从 0 起）
 * 经引擎线程级迭代通道注入内部流程（组件内部状态，不写入上下文变量）。
 * <p>两种模式：</p>
 * <ul>
 *   <li>ITERATE（默认）：上游每行执行一次内部流程，直到上游读完或达到次数上限；</li>
 *   <li>WHILE 条件循环：每行进入前评估执行条件（SnEL，基于上下文变量），不满足即提前结束。</li>
 * </ul>
 * <p>「完成」输出锚点按批流式输出循环处理后的行（列结构继承上游）：每行取当前迭代的 {@code item}，
 * 内部流程对 item 的修改会被保留；下游取一批才迭代一批，内存只驻留当前批（不整表物化，
 * 也不绕过物化预算），并受次数上限、可选的最长执行时长与运行取消约束。</p>
 *
 * @since 0.0.1
 */
@Component
public class LoopContainerNode implements NodeHandler {
    /**
     * 节点类型
     */
    public static final String TYPE = "builtin:loop";
    /**
     * 循环模式：遍历
     */
    private static final String MODE_ITERATE = "ITERATE";
    /**
     * 循环模式：条件循环
     */
    private static final String MODE_WHILE = "WHILE";
    /**
     * 默认次数上限（与物化预算联动：实际上限取「本值」与「物化预算行数」中的较小者）
     */
    private static final int DEFAULT_MAX_ITERATIONS = 500;
    /**
     * 次数上限最大值
     */
    private static final int MAX_ITERATIONS_LIMIT = 100_000;
    /**
     * 最长执行时长缺省值（秒，0=不限：由运行级总超时兜底）
     */
    private static final int DEFAULT_MAX_DURATION_SECONDS = 0;
    /**
     * 子流程执行器
     */
    @Inject
    private SubFlowExecutor subFlowExecutor;

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String displayName() {
        return "循环容器";
    }

    @Override
    public String group() {
        return "flow";
    }

    @Override
    public String description() {
        return "对上游数据逐行执行内部流程（或按条件循环），受次数上限约束；"
                + "循环结果按批流式传给下游（不整表驻留内存），每行保留内部流程对 item 的修改";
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
    public boolean memResident() {
        return false;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                PropertyField.select("loopMode", "循环模式", List.of(
                        new PropertyField.PropertyOption(MODE_ITERATE, "遍历上游数据"),
                        new PropertyField.PropertyOption(MODE_WHILE, "条件循环")
                ), MODE_ITERATE)
                        .withNote("遍历：上游每行执行一次内部流程；条件循环：每行进入前检查执行条件"),
                new PropertyField("condition", "执行条件", "expr", false, List.of(), null, "如 {{index}} < 10",
                        "SnEL 表达式，为真继续循环；为假提前结束", null, "loopMode == 'WHILE'", null, List.of()),
                PropertyField.number("maxIterations", "循环次数上限", DEFAULT_MAX_ITERATIONS)
                        .withRule(com.openloom.dataflow.engine.node.FieldRule.min(1, "循环次数上限至少为 1"))
                        .withRule(com.openloom.dataflow.engine.node.FieldRule.max(MAX_ITERATIONS_LIMIT,
                                "循环次数上限不能超过 " + MAX_ITERATIONS_LIMIT))
                        .withNote("实际上限还受平台物化预算的行数上限约束，取两者较小值"),
                PropertyField.number("maxDurationSeconds", "最长执行时长（秒）", DEFAULT_MAX_DURATION_SECONDS)
                        .withRule(com.openloom.dataflow.engine.node.FieldRule.min(0, "最长执行时长不能为负"))
                        .withNote("0 表示不限（仍受运行级总超时约束）；超时即中止本次运行"),
                new PropertyField("subFlow", "内部流程", "subflow", true, List.of(), null, null,
                        "每行执行一次的内部流程；内部无入线的节点自动接收当前行数据",
                        "内部流程可用 item/index 变量；循环结束后「完成」锚点输出处理后的全部行", null, null, List.of())
        );
    }

    @Override
    public void validate(Map<String, Object> properties) {
        String mode = modeOf(properties);
        if (MODE_WHILE.equals(mode)) {
            Object condition = properties.get("condition");
            AssertUtils.notEmpty(condition == null ? "" : String.valueOf(condition).trim(),
                    "条件循环需配置执行条件");
        }
        int max = maxIterationsOf(properties);
        AssertUtils.isTrue(max >= 1 && max <= MAX_ITERATIONS_LIMIT,
                "循环次数上限需在 1 ~ " + MAX_ITERATIONS_LIMIT + " 之间，实际 " + max);
        AssertUtils.isTrue(maxDurationSecondsOf(properties) >= 0, "最长执行时长不能为负");
        parseSubFlow(properties);
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        List<ColumnSchema> columns = upstream.columns();
        Map<String, Object> properties = ctx.properties();
        String mode = modeOf(properties);
        int max = effectiveMaxIterations(ctx, maxIterationsOf(properties));
        DfDefinition subFlow = parseSubFlow(properties);
        // 内部流程只在进入迭代前编译一次，全部迭代复用同一骨架
        SubFlowExecutor.LoopPlan loopPlan = subFlowExecutor.prepare(subFlow);
        String condition = properties.get("condition") == null
                ? "" : String.valueOf(properties.get("condition")).trim();
        long maxDurationMillis = maxDurationSecondsOf(properties) * 1000L;
        // 流式输出：下游每取一批才迭代一批，内存只驻留当前批（不再累积全部迭代行、绕过物化预算）
        return new DataSet[]{StreamDataSet.of(upstream, columns,
                new LoopBatches(ctx, upstream, columns, loopPlan, mode, condition, max, maxDurationMillis),
                upstream.estimatedRows())};
    }

    /**
     * 循环输出批迭代器：每次拉一个上游批，批内逐行执行内部流程后整批交出；
     * 达到次数上限/条件不满足/超过时长上限即停止（已处理行先交出，再结束）
     */
    private final class LoopBatches implements Iterator<Batch> {
        /**
         * 容器节点上下文（变量共享、取消与预算沿用）
         */
        private final NodeContext ctx;
        /**
         * 上游数据集（截断时关闭，释放已预取批次）
         */
        private final DataSet upstream;
        /**
         * 输出列结构（继承上游）
         */
        private final List<ColumnSchema> columns;
        /**
         * 预编译的内部流程
         */
        private final SubFlowExecutor.LoopPlan loopPlan;
        /**
         * 循环模式
         */
        private final String mode;
        /**
         * 条件循环表达式
         */
        private final String condition;
        /**
         * 实际次数上限（已与物化预算联动）
         */
        private final int maxIterations;
        /**
         * 最长执行时长（毫秒，非正数=不限）
         */
        private final long maxDurationMillis;
        /**
         * 迭代开始时刻（首次取批时计时）
         */
        private final long startedNanos = System.nanoTime();
        /**
         * 已进入的迭代序号
         */
        private int index;
        /**
         * 上游批迭代器（惰性创建，数据集只能消费一次）
         */
        private Iterator<Batch> source;
        /**
         * 预取批
         */
        private Batch nextBatch;
        /**
         * 是否已结束
         */
        private boolean finished;

        private LoopBatches(NodeContext ctx, DataSet upstream, List<ColumnSchema> columns,
                            SubFlowExecutor.LoopPlan loopPlan, String mode, String condition,
                            int maxIterations, long maxDurationMillis) {
            this.ctx = ctx;
            this.upstream = upstream;
            this.columns = columns;
            this.loopPlan = loopPlan;
            this.mode = mode;
            this.condition = condition;
            this.maxIterations = maxIterations;
            this.maxDurationMillis = maxDurationMillis;
        }

        @Override
        public boolean hasNext() {
            advance();
            return nextBatch != null;
        }

        @Override
        public Batch next() {
            advance();
            if (nextBatch == null) {
                throw new NoSuchElementException();
            }
            Batch batch = nextBatch;
            nextBatch = null;
            return batch;
        }

        /**
         * 预取下一个输出批：逐行执行内部流程，达到终止条件时交出已处理行后结束
         */
        private void advance() {
            if (nextBatch != null || finished) {
                return;
            }
            if (!canContinue()) {
                return;
            }
            if (source == null) {
                source = upstream.batches();
            }
            while (source.hasNext()) {
                Batch input = source.next();
                List<Row> rows = input.rows();
                List<Row> output = new ArrayList<>(rows.size());
                boolean stopped = false;
                for (Row row : rows) {
                    if (!canContinue()) {
                        stopped = true;
                        break;
                    }
                    // item/index 属组件内部迭代状态：经引擎线程级迭代通道传给内部流程，不写入上下文变量
                    Map<String, Object> item = rowMap(columns, row);
                    subFlowExecutor.run(loopPlan, ctx, DataSet.of(columns, List.of(row)), item, index);
                    output.add(toRow(columns, item));
                    index++;
                }
                nextBatch = output.isEmpty() ? null : new Batch(input.number(), output);
                if (stopped) {
                    // 终止条件在批中途满足：交出已处理的行后结束
                    finished = true;
                }
                if (nextBatch != null) {
                    return;
                }
                if (finished) {
                    return;
                }
                // 空批（上游批无行）继续取下一批
            }
            finished = true;
        }

        /**
         * 是否可继续下一轮迭代：取消、次数上限、条件循环表达式、时长上限逐项检查
         *
         * @return 可继续返回 true（不可继续时已置结束标记）
         */
        private boolean canContinue() {
            if (ctx.isCanceled()) {
                throw new BusinessException("节点[" + ctx.nodeName() + "]运行已取消");
            }
            if (index >= maxIterations) {
                finished = true;
                upstream.close();
                ctx.log("达到循环次数上限 " + maxIterations + "，剩余数据不再处理");
                return false;
            }
            if (MODE_WHILE.equals(mode) && !conditionMet(ctx, condition, index)) {
                finished = true;
                return false;
            }
            if (maxDurationMillis > 0
                    && (System.nanoTime() - startedNanos) / 1_000_000L >= maxDurationMillis) {
                throw new BusinessException("节点[" + ctx.nodeName() + "]循环执行超过时长上限 "
                        + (maxDurationMillis / 1000L) + " 秒（已执行 " + index + " 次迭代），已中止本次运行");
            }
            return true;
        }
    }

    /**
     * 迭代后行：内部流程对 item 的修改直接体现在同一 Map 上，按上游列结构组装
     *
     * @param columns 列结构
     * @param item    当前迭代行（列名 → 值）
     * @return 处理后行
     */
    private static Row toRow(List<ColumnSchema> columns, Map<String, Object> item) {
        Object[] values = new Object[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            values[i] = item.get(columns.get(i).name());
        }
        return new Row(values);
    }

    /**
     * 实际次数上限：配置值与物化预算行数上限取较小者（预算为 0 表示不限，按配置值）
     *
     * @param ctx 节点上下文
     * @param max 配置的次数上限
     * @return 实际生效的次数上限
     */
    private int effectiveMaxIterations(NodeContext ctx, int max) {
        long budgetRows = ctx.budget() == null ? 0L : ctx.budget().maxRows();
        if (budgetRows > 0 && budgetRows < max) {
            ctx.log("循环次数上限 " + max + " 超过物化预算行数上限 " + budgetRows + "，按 " + budgetRows + " 执行");
            return (int) budgetRows;
        }
        return max;
    }

    /**
     * 读取最长执行时长（秒，缺省 {@value #DEFAULT_MAX_DURATION_SECONDS} 即不限）
     *
     * @param properties 节点配置
     * @return 秒数
     */
    private int maxDurationSecondsOf(Map<String, Object> properties) {
        Object value = properties.get("maxDurationSeconds");
        if (value == null) {
            return DEFAULT_MAX_DURATION_SECONDS;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new BusinessException("最长执行时长必须是整数（秒），实际 " + value);
        }
    }

    /**
     * 读取循环模式（缺省遍历）
     *
     * @param properties 节点配置
     * @return 模式（大写）
     */
    private String modeOf(Map<String, Object> properties) {
        Object mode = properties.get("loopMode");
        return mode == null || String.valueOf(mode).isBlank()
                ? MODE_ITERATE : String.valueOf(mode).trim().toUpperCase();
    }

    /**
     * 读取次数上限（缺省 {@value #DEFAULT_MAX_ITERATIONS}）
     *
     * @param properties 节点配置
     * @return 上限
     */
    private int maxIterationsOf(Map<String, Object> properties) {
        Object value = properties.get("maxIterations");
        if (value == null) {
            return DEFAULT_MAX_ITERATIONS;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new BusinessException("循环次数上限必须是整数，实际 " + value);
        }
    }

    /**
     * 解析内部流程定义（兼容对象与 JSON 文本两种配置形态）
     *
     * @param properties 节点配置
     * @return 子流程定义（非空）
     */
    private DfDefinition parseSubFlow(Map<String, Object> properties) {
        Object raw = properties == null ? null : properties.get("subFlow");
        if (raw == null) {
            throw new BusinessException("循环容器未配置内部流程，请先编辑内部流程");
        }
        DfDefinition subFlow;
        try {
            subFlow = raw instanceof String text
                    ? JsonUtils.deserialize(text, DfDefinition.class)
                    : JsonUtils.deserialize(JsonUtils.serialize(raw), DfDefinition.class);
        } catch (Exception e) {
            throw new BusinessException("循环容器内部流程解析失败", e.getMessage());
        }
        AssertUtils.notNull(subFlow, "循环容器内部流程为空，请先编辑内部流程");
        AssertUtils.isTrue(subFlow.getNodes() != null && !subFlow.getNodes().isEmpty(),
                "循环容器内部流程为空，请先编辑内部流程");
        return subFlow;
    }

    /**
     * 求值条件循环的执行条件（进入下一轮前评估：求值上下文注入即将处理的序号 index）
     *
     * @param ctx       节点上下文
     * @param condition 条件表达式
     * @param index     即将处理的迭代序号
     * @return 为真返回 true
     */
    private boolean conditionMet(NodeContext ctx, String condition, int index) {
        if (condition.isEmpty()) {
            throw new BusinessException("节点[" + ctx.nodeName() + "]条件循环未配置执行条件");
        }
        Map<String, Object> scope = new LinkedHashMap<>(ctx.vars());
        scope.put("index", index);
        Object value;
        try {
            value = SnEL.eval(condition, scope);
        } catch (RuntimeException e) {
            throw new BusinessException("节点[" + ctx.nodeName() + "]执行条件求值失败[" + condition + "]："
                    + e.getMessage());
        }
        return Boolean.TRUE.equals(value);
    }

    /**
     * 行数据转列名映射（注入 item 变量）
     *
     * @param columns 列结构
     * @param row     行
     * @return 列名 → 值
     */
    private Map<String, Object> rowMap(List<ColumnSchema> columns, Row row) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < columns.size() && i < row.size(); i++) {
            map.put(columns.get(i).name(), row.get(i));
        }
        return map;
    }
}
