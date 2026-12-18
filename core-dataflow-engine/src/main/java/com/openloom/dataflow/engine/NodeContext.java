package com.openloom.dataflow.engine;

import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.dataflow.spi.DataflowHttpRequest;

import javax.sql.DataSource;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * 节点上下文：节点执行期可见的受控能力面（稳定契约，能力面宁窄勿宽，后续只增 default/新方法）。
 * <p>不暴露引擎内部对象（拓扑、线程池、产物表）；扩展节点与内置节点拿到的是同一套能力。</p>
 *
 * @since 0.0.1
 */
public final class NodeContext {
    /**
     * 运行级共享状态
     */
    private final DataFlowContext flow;
    /**
     * 节点ID
     */
    private final String nodeId;
    /**
     * 节点名称
     */
    private final String nodeName;
    /**
     * 节点类型
     */
    private final String nodeType;
    /**
     * 节点配置（只读）
     */
    private final Map<String, Object> properties;
    /**
     * 是否存在下游出边
     */
    private final boolean hasDownstream;
    /**
     * 节点自行上报的输入行数（-1=未上报）
     */
    private final AtomicLong reportedRowsIn = new AtomicLong(-1);
    /**
     * 节点自行上报的输出行数（-1=未上报）
     */
    private final AtomicLong reportedRowsOut = new AtomicLong(-1);

    /**
     * 构造节点上下文（引擎专用；不声明下游，按无下游处理）
     *
     * @param flow       运行级状态
     * @param nodeId     节点ID
     * @param nodeName   节点名称
     * @param nodeType   节点类型
     * @param properties 节点配置
     */
    NodeContext(DataFlowContext flow, String nodeId, String nodeName, String nodeType, Map<String, Object> properties) {
        this(flow, nodeId, nodeName, nodeType, properties, false);
    }

    /**
     * 构造节点上下文（引擎专用）
     *
     * @param flow          运行级状态
     * @param nodeId        节点ID
     * @param nodeName      节点名称
     * @param nodeType      节点类型
     * @param properties    节点配置
     * @param hasDownstream 是否存在下游出边
     */
    NodeContext(DataFlowContext flow, String nodeId, String nodeName, String nodeType, Map<String, Object> properties,
                boolean hasDownstream) {
        this.flow = flow;
        this.nodeId = nodeId;
        this.nodeName = nodeName;
        this.nodeType = nodeType;
        this.properties = properties == null ? Map.of() : Collections.unmodifiableMap(properties);
        this.hasDownstream = hasDownstream;
    }

    /**
     * 节点ID
     *
     * @return 节点ID
     */
    public String nodeId() {
        return nodeId;
    }

    /**
     * 节点名称
     *
     * @return 节点名称
     */
    public String nodeName() {
        return nodeName;
    }

    /**
     * 节点类型
     *
     * @return 节点类型
     */
    public String nodeType() {
        return nodeType;
    }

    /**
     * 节点配置（只读）
     *
     * @return 配置映射
     */
    public Map<String, Object> properties() {
        return properties;
    }

    /**
     * 读取字符串配置项
     *
     * @param key 配置键
     * @return 字符串值，缺失或非字符串时为空串
     */
    public String str(String key) {
        Object value = properties.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 读取整数配置项
     *
     * @param key          配置键
     * @param defaultValue 缺失时的默认值
     * @return 整数值
     */
    public int intOf(String key, int defaultValue) {
        Object value = properties.get(key);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 读取布尔配置项
     *
     * @param key          配置键
     * @param defaultValue 缺失时的默认值
     * @return 布尔值
     */
    public boolean bool(String key, boolean defaultValue) {
        Object value = properties.get(key);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(value).trim());
    }

    /**
     * 是否存在下游出边（节点据此决定是否需要把上游数据透传给下游）
     *
     * @return 有下游出边返回 true
     */
    public boolean hasDownstream() {
        return hasDownstream;
    }

    /**
     * 运行级上下文（引擎内部协作使用：子流程执行器设置迭代输入与清理产物；扩展节点请勿依赖）
     *
     * @return 运行上下文
     */
    public DataFlowContext flow() {
        return flow;
    }

    /**
     * 变量通道（SnEL 求值上下文）
     *
     * @return 变量映射
     */
    public Map<String, Object> vars() {
        return flow.vars();
    }

    /**
     * 表达式求值上下文：上下文变量 + 循环容器当前迭代的 item/index
     * （item/index 仅在循环内部流程可见，不写入变量通道）
     *
     * @return 求值上下文（只读）
     */
    public Map<String, Object> evalVars() {
        return flow.evalVars();
    }

    /**
     * 循环容器当前迭代行（仅内部流程节点读取；主流程为空）
     *
     * @return 列名 → 值，可空
     */
    public Map<String, Object> loopItem() {
        DataFlowContext.LoopIteration iteration = flow.getLoopIteration();
        return iteration == null ? null : iteration.item();
    }

    /**
     * 循环容器当前迭代序号（仅内部流程节点读取；主流程为 0）
     *
     * @return 迭代序号
     */
    public int loopIndex() {
        DataFlowContext.LoopIteration iteration = flow.getLoopIteration();
        return iteration == null ? 0 : iteration.index();
    }

    /**
     * 运行级句柄缓存（按节点ID隔离）：同一运行内本节点按 key 只计算一次，
     * 供节点缓存编译产物、容器句柄等与运行无关的重复开销（循环容器逐行执行时尤其明显）
     *
     * @param key      缓存键（节点内唯一）
     * @param supplier 首次取值计算（返回 null 时不缓存）
     * @return 缓存值（首次为 supplier 的结果）
     */
    public Object memo(String key, Supplier<Object> supplier) {
        return flow.memo(nodeId + ':' + key, supplier);
    }

    /**
     * 写入上下文变量（约定仅"设置变量"节点使用；值为空表示清除该变量）
     *
     * @param name  变量名
     * @param value 变量值，可空
     */
    public void setVar(String name, Object value) {
        flow.setVar(name, value);
    }

    /**
     * 按固化白名单获取数据源
     *
     * @param dsRef 数据源名（空=默认数据源）
     * @return 数据源
     */
    public DataSource dataSource(String dsRef) {
        return flow.dataSource(dsRef);
    }

    /**
     * 获取 HTTP 访问入口（经宿主网关，统一走平台 HttpSupport）
     *
     * @param url    URL
     * @param method 请求方法
     * @return 请求实例
     */
    public DataflowHttpRequest http(String url, HttpMethodEnum method) {
        return flow.http(url, method);
    }

    /**
     * 运行日志（正式运行实时落库，试运行进结果日志）
     *
     * @param message 日志内容
     */
    public void log(String message) {
        flow.log(nodeId, nodeName, message);
    }

    /**
     * 记录节点预览附加信息（仅预览模式使用，正式运行忽略）
     *
     * @param key   信息键
     * @param value 信息值，空值不记录
     */
    public void previewAttr(String key, Object value) {
        flow.putPreviewAttr(key, value);
    }

    /**
     * 是否已请求取消（长循环内应按批次轮询）
     *
     * @return 已取消返回 true
     */
    public boolean isCanceled() {
        return flow.isCanceled();
    }

    /**
     * 子流程当前迭代的输入数据集（仅循环容器内部节点读取；主流程为空）
     *
     * @return 当前迭代输入，可空
     */
    public DataSet nestedInput() {
        return flow.getNestedInput();
    }

    /**
     * 当前线程的子流程嵌套深度（主流程为 0；子流程执行器据此做深度上限校验）
     *
     * @return 嵌套深度
     */
    public int nestedDepth() {
        return flow.getNestedDepth();
    }

    /**
     * 保存接口输出收集结果（接口输出节点专用：消费上游后按配置收集返回行）
     *
     * @param rowsIn 读取行数
     * @param rows   收集到的返回行
     */
    public void putApiOutResult(long rowsIn, List<Map<String, Object>> rows) {
        flow.putApiOutResult(nodeId, rowsIn, rows);
    }

    /**
     * 运行限额
     *
     * @return 限额
     */
    public RunLimits limits() {
        return flow.getLimits();
    }

    /**
     * 物化预算
     *
     * @return 预算
     */
    public MaterializeBudget budget() {
        return flow.getBudget();
    }

    /**
     * 写节点分段提交行数
     *
     * @return 行数阈值（非正数=整条流一次提交）
     */
    public long writeCommitRows() {
        return flow.getWriteCommitRows();
    }

    /**
     * 是否试运行（写节点应转 dry-run）
     *
     * @return 试运行返回 true
     */
    public boolean dryRun() {
        return flow.isDryRun();
    }

    /**
     * 是否节点预览（SQL 模板缺变量绑定 NULL 并回告）
     *
     * @return 预览返回 true
     */
    public boolean preview() {
        return flow.isPreview();
    }

    /**
     * 预览时缺失的模板变量表达式（预览口径下由节点追加）
     *
     * @return 缺失表达式清单
     */
    public List<String> missingVars() {
        return flow.getMissingVars();
    }

    /**
     * 触发上下文（审计与表达式引用）
     *
     * @return 触发上下文
     */
    public TriggerContext trigger() {
        return flow.getTrigger();
    }

    /**
     * 落盘节点样例数据（试运行调试用）
     *
     * @param text 样例 JSON 文本
     * @return 文件ID，未配置回调或失败时返回 null
     */
    public Long storeSample(String text) {
        DataFlowContext.SampleSink sink = flow.getSampleSink();
        return sink == null ? null : sink.store(nodeId, text);
    }

    /**
     * 节点输入行数汇总（日志用）
     *
     * @param inputs 入边数据集
     * @return 总行数
     */
    public static long countRows(List<DataSet> inputs) {
        long total = 0;
        for (DataSet ds : inputs) {
            long estimate = ds.estimatedRows();
            if (estimate > 0) {
                total += estimate;
            }
        }
        return total;
    }

    /**
     * 上报节点实际行数（写节点消费完流后调用；引擎优先采用上报值，未上报时用数据集预估值）
     *
     * @param rowsIn  输入行数
     * @param rowsOut 输出/已写入行数
     */
    public void reportRows(long rowsIn, long rowsOut) {
        reportedRowsIn.set(rowsIn);
        reportedRowsOut.set(rowsOut);
    }

    /**
     * 节点上报的输入行数
     *
     * @return 行数，未上报为 -1
     */
    public long reportedRowsIn() {
        return reportedRowsIn.get();
    }

    /**
     * 节点上报的输出行数
     *
     * @return 行数，未上报为 -1
     */
    public long reportedRowsOut() {
        return reportedRowsOut.get();
    }
}
