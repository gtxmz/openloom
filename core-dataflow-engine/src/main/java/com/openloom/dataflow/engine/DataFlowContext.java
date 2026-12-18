package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.dataflow.spi.DataflowGateways;
import com.openloom.dataflow.spi.DataflowHttpRequest;
import lombok.Getter;
import lombok.Setter;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * 一次运行的共享状态：变量通道、节点产物、日志、取消标记、限额与授权数据源白名单。
 * <p>线程安全：同层节点并行执行，变量与产物用并发容器；日志列表同步包装。</p>
 *
 * @since 0.0.1
 */
public class DataFlowContext {
    /**
     * 运行级总超时默认值（毫秒，30 分钟）：正式运行未配置时使用，保证任何运行都有上限
     */
    public static final long DEFAULT_RUN_TIMEOUT_MILLIS = 1_800_000L;
    /**
     * 内存日志条数上限（2000 条）：内存里的日志副本只服务于「试运行结果回显」与调试，
     * 正式运行的日志由运行监听器落库；不设上限时大循环流可把日志列表撑到数万条。
     */
    private static final int MAX_LOG_ENTRIES = 2000;
    /**
     * 内存日志总字节上限（256KB）：单条日志可能很长（异常堆栈/打印对象），仅靠条数上限约束不足，
     * 必须在条数之外再压一层字节预算，两条上限任一触顶即丢弃并计数。
     */
    private static final int MAX_LOG_BYTES = 256 * 1024;
    /**
     * 推模型接口输出保留行数上限（5 万行）：与 {@link MaterializeBudget#DEFAULT} 的行数预算同口径——
     * 接口输出的本质就是把上游结果物化进内存，节点自身 maxRows 更小时以节点配置为准，
     * 这里给的是「配置被写大/被绕过」时的运行级兜底，防止单次运行的无界驻留。
     */
    private static final long MAX_API_OUT_ROWS = 50_000L;
    /**
     * 推模型接口输出保留字节预算（32MB）：与物化预算默认字节上限同口径，按行值粗略估算
     * （文本按 UTF-8 上界 3 字节/字符），超预算即截断并记录截断标记。
     */
    private static final long MAX_API_OUT_BYTES = 32L * 1024 * 1024;
    /**
     * 变量通道（SnEL 求值上下文的数据来源；只能由触发入参、系统变量、变量输出节点产生）
     */
    private final Map<String, Object> vars = new ConcurrentHashMap<>();
    /**
     * 节点产物：节点ID → 各输出端口的 DataSet（引擎写入，输出裁剪读取）
     */
    private final Map<String, List<DataSet>> nodeResults = new ConcurrentHashMap<>();
    /**
     * 接口输出收集结果：节点ID → 收集到的返回行（推模型下由接口输出节点在运行中收集）
     */
    private final Map<String, ApiOutResult> apiOutResults = new ConcurrentHashMap<>();
    /**
     * 因运行级预算被截断的接口输出节点ID（供调用方判定返回行是否完整）
     */
    private final Set<String> apiOutTruncatedNodes = ConcurrentHashMap.newKeySet();
    /**
     * 运行日志（按发生顺序）
     */
    private final List<String> logs = Collections.synchronizedList(new ArrayList<>());
    /**
     * 内存日志已占用字节数（受 {@link #logs} 监视器保护）
     */
    private int logBytes;
    /**
     * 因条数/字节上限被丢弃的内存日志条数（受 {@link #logs} 监视器保护）
     */
    private long droppedLogs;
    /**
     * 取消标记（批次边界轮询）
     */
    private final AtomicBoolean canceled = new AtomicBoolean(false);
    /**
     * 变量变更版本（每次写入递增，运行记录据此跳过无变更的快照）
     */
    private final AtomicLong varsVersion = new AtomicLong();
    /**
     * 授权数据源白名单（流定义固化的 datasourceRefs；空串代表默认数据源）
     */
    private final Set<String> allowedDataSources;
    /**
     * 数据源句柄缓存
     */
    private final Map<String, DataSource> dataSourceCache = new ConcurrentHashMap<>();
    /**
     * 运行级句柄缓存（脚本编译产物、容器句柄等与运行无关的重复开销，按 key 只计算一次）
     */
    private final Map<String, Object> memo = new ConcurrentHashMap<>();
    /**
     * 触发上下文
     */
    @Getter
    private final TriggerContext trigger;
    /**
     * 运行实例ID（试运行未落库时为空）
     */
    @Getter
    private final Long runId;
    /**
     * 运行限额
     */
    @Getter
    private final RunLimits limits;
    /**
     * 物化预算
     */
    @Getter
    private final MaterializeBudget budget;
    /**
     * 样例落盘回调（可空；试运行/调试图标时由服务层注入）
     */
    @Getter
    private final SampleSink sampleSink;
    /**
     * 是否试运行（写节点转 dry-run，读节点全量读取保证结果与正式运行一致）
     */
    @Getter
    @Setter
    private boolean dryRun;
    /**
     * 是否节点预览（预览口径：SQL 模板缺变量绑定 NULL 并回告，见 {@link #missingVars}）
     */
    @Getter
    @Setter
    private boolean preview;
    /**
     * 预览时缺失的模板变量表达式（按出现顺序）
     */
    @Getter
    private final List<String> missingVars = Collections.synchronizedList(new ArrayList<>());
    /**
     * 节点预览附加信息（仅节点预览使用：原始响应、JSONPath 提取结果等，不参与正式运行）
     */
    @Getter
    private final Map<String, Object> previewAttrs = new ConcurrentHashMap<>();
    /**
     * 子流程当前迭代的输入数据集（按线程隔离：每个节点线程读到的是所属子流程的输入；主流程为空）
     */
    private final ThreadLocal<DataSet> nestedInput = new ThreadLocal<>();
    /**
     * 循环迭代上下文（按线程隔离：循环容器子流程节点读到当前迭代行与序号；主流程为空）。
     * <p>组件内部的迭代状态，不进入 {@link #vars()} 变量通道。</p>
     */
    private final ThreadLocal<LoopIteration> loopIteration = new ThreadLocal<>();
    /**
     * 子流程嵌套深度（按线程隔离：节点线程执行期间为该子流程深度；主流程为 0）
     */
    private final ThreadLocal<Integer> nestedDepth = ThreadLocal.withInitial(() -> 0);
    /**
     * 运行监听器（正式运行时挂接，节点日志据此实时落库；试运行为空）
     */
    private volatile DataFlowRunListener listener;
    /**
     * 连线通道队列容量（批，默认 4）：由服务层按平台配置注入
     */
    @Getter
    @Setter
    private int edgeQueueCapacity = 4;
    /**
     * 连线停滞告警阈值（毫秒，非正数关闭）：由服务层按平台配置注入
     */
    @Getter
    @Setter
    private long edgeStallMillis = 0L;
    /**
     * 取消/失败后等待节点线程退出的宽限（毫秒，默认 5000）：由服务层按平台配置注入
     */
    @Getter
    @Setter
    private long cancelGraceMillis = 5_000L;
    /**
     * 写节点分段提交行数（非正数=整条流一次提交）：由服务层按平台配置注入
     */
    @Getter
    @Setter
    private long writeCommitRows = 0L;
    /**
     * 写节点等待互斥许可/全局写锁的最长时间（毫秒，默认 60000）：超时使该节点失败而非无限排队，
     * 等待期间按切片检查运行取消；由服务层按平台配置注入，非正数按默认值处理
     */
    @Getter
    @Setter
    private long writeLockTimeoutMillis = 60_000L;
    /**
     * 运行级总超时（毫秒）：超时后交出取消语义并中止全部通道，不允许为0（无超时会放任节点卡死）
     */
    private long runTimeoutMillis = DEFAULT_RUN_TIMEOUT_MILLIS;
    /**
     * 运行开始时刻（构造即固定，运行级超时按此计时）
     */
    private final long startedAtMillis = System.currentTimeMillis();
    /**
     * 运行级超时标记（首个超时判定置位，避免重复收口）
     */
    private final AtomicBoolean timedOut = new AtomicBoolean();
    /**
     * 运行级超时原因（写运行记录 errorMessage 用）
     */
    private volatile String timeoutMessage;

    /**
     * 构造运行上下文
     *
     * @param trigger            触发上下文
     * @param runId              运行实例ID，可空
     * @param allowedDataSources 授权数据源名清单（空串=默认数据源）
     * @param limits             运行限额
     * @param budget             物化预算
     * @param sampleSink         样例落盘回调，可空
     */
    public DataFlowContext(TriggerContext trigger, Long runId, Set<String> allowedDataSources,
                           RunLimits limits, MaterializeBudget budget, SampleSink sampleSink) {
        this.trigger = trigger;
        this.runId = runId;
        this.allowedDataSources = allowedDataSources == null ? Set.of("") : Set.copyOf(allowedDataSources);
        this.limits = limits == null ? RunLimits.DEFAULT : limits;
        this.budget = budget == null ? MaterializeBudget.DEFAULT : budget;
        this.sampleSink = sampleSink;
        // 系统变量与触发入参进入变量通道
        String triggerType = trigger.source() == null ? "" : trigger.source().name();
        vars.put("triggerType", triggerType);
        vars.put("now", LocalDateTime.now());
        if (runId != null) {
            vars.put("runId", runId);
        }
        if (trigger.operatorId() != null) {
            vars.put("operatorId", trigger.operatorId());
        }
        if (trigger.operatorName() != null) {
            vars.put("operatorName", trigger.operatorName());
        }
        if (trigger.compId() != null) {
            vars.put("compId", trigger.compId());
        }
        if (trigger.inputVars() != null) {
            //入参通道可能含空值（如无请求体时 body=null），ConcurrentHashMap 不允许空键值，按 setVar 语义逐个写入
            trigger.inputVars().forEach((name, value) -> {
                if (name != null) {
                    setVar(name, value);
                }
            });
        }
    }

    /**
     * 变量通道（只读视图之外的写入请走 {@link #setVar}）
     *
     * @return 变量映射（可变，调用方按约定不直接改）
     */
    public Map<String, Object> vars() {
        return vars;
    }

    /**
     * 写入上下文变量（变量通道不接受 null 值，值为空表示清除该变量）
     *
     * @param name  变量名
     * @param value 变量值，可空
     */
    public void setVar(String name, Object value) {
        varsVersion.incrementAndGet();
        if (value == null) {
            vars.remove(name);
            return;
        }
        vars.put(name, value);
    }

    /**
     * 变量变更版本（写入/清除均递增；供运行记录按需刷新快照）
     *
     * @return 当前版本号
     */
    public long varsVersion() {
        return varsVersion.get();
    }

    /**
     * 读取上下文变量
     *
     * @param name 变量名
     * @return 变量值，可空
     */
    public Object getVar(String name) {
        return vars.get(name);
    }

    /**
     * 运行级句柄缓存：同一运行内按 key 只计算一次（供节点缓存编译产物、容器句柄等与运行无关的重复开销）
     *
     * @param key      缓存键（调用方保证运行内唯一）
     * @param supplier 首次取值计算（返回 null 时不缓存）
     * @return 缓存值（首次为 supplier 的结果）
     */
    public Object memo(String key, Supplier<Object> supplier) {
        return memo.computeIfAbsent(key, name -> supplier.get());
    }

    /**
     * 保存节点产物（引擎调用）
     *
     * @param nodeId  节点ID
     * @param outputs 各输出端口数据集
     */
    public void putNodeResult(String nodeId, List<DataSet> outputs) {
        nodeResults.put(nodeId, outputs);
    }

    /**
     * 读取节点产物
     *
     * @param nodeId 节点ID
     * @return 各输出端口数据集，不存在时为 null
     */
    public List<DataSet> nodeResult(String nodeId) {
        return nodeResults.get(nodeId);
    }

    /**
     * 保存接口输出收集结果（推模型下由接口输出节点在 handle 内收集）。
     * <p>按运行级预算裁剪：最多保留 {@value #MAX_API_OUT_ROWS} 行、{@value #MAX_API_OUT_BYTES} 字节
     * （按行值粗略估算），超限截断并记入 {@link #apiOutTruncated(String)} 标记；rowsIn 保持真实读取行数，
     * 便于调用方按「截断」口径提示而不是把截断当成真实行数。</p>
     *
     * @param nodeId 接口输出节点ID
     * @param rowsIn 读取行数
     * @param rows   收集到的返回行（字段已按配置过滤）
     */
    public void putApiOutResult(String nodeId, long rowsIn, List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            apiOutTruncatedNodes.remove(nodeId);
            apiOutResults.put(nodeId, new ApiOutResult(rowsIn, List.of()));
            return;
        }
        int keep = (int) Math.min(rows.size(), MAX_API_OUT_ROWS);
        var kept = new ArrayList<Map<String, Object>>(keep);
        long bytes = 0;
        for (int i = 0; i < keep; i++) {
            Map<String, Object> row = rows.get(i);
            long size = estimateRowBytes(row);
            if (bytes + size > MAX_API_OUT_BYTES) {
                break;
            }
            kept.add(row);
            bytes += size;
        }
        if (kept.size() < rows.size()) {
            apiOutTruncatedNodes.add(nodeId);
            // 截断必须在运行日志留痕：rowsIn 仍是真实读取行数，不提示会让调用方把「少了行」误判成数据缺失
            log("接口输出节点[" + nodeId + "]返回行超过运行级上限（" + MAX_API_OUT_ROWS + " 行 / "
                    + (MAX_API_OUT_BYTES / (1024 * 1024)) + "MB），仅保留前 " + kept.size() + " 行");
        } else {
            apiOutTruncatedNodes.remove(nodeId);
        }
        apiOutResults.put(nodeId, new ApiOutResult(rowsIn, List.copyOf(kept)));
    }

    /**
     * 读取接口输出收集结果
     *
     * @param nodeId 接口输出节点ID
     * @return 收集结果，节点未执行或失败时为 null
     */
    public ApiOutResult apiOutResult(String nodeId) {
        return apiOutResults.get(nodeId);
    }

    /**
     * 接口输出收集结果是否被运行级预算截断（行数/字节任一超限即视为截断，返回行不完整）
     *
     * @param nodeId 接口输出节点ID
     * @return 已截断返回 true
     */
    public boolean apiOutTruncated(String nodeId) {
        return apiOutTruncatedNodes.contains(nodeId);
    }

    /**
     * 单行粗略字节估算（接口输出预算用）：文本按 UTF-8 上界 3 字节/字符，其余按对象头近似；
     * 只做数量级约束，不逐值序列化（避免为了估算反而把内存放大）
     *
     * @param row 行（列名 → 值）
     * @return 估算字节数
     */
    private static long estimateRowBytes(Map<String, Object> row) {
        long bytes = 32;
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            String name = entry.getKey();
            bytes += 16L + 3L * (name == null ? 0 : name.length());
            Object value = entry.getValue();
            if (value == null) {
                bytes += 4;
            } else if (value instanceof CharSequence text) {
                bytes += 3L * text.length();
            } else if (value instanceof byte[] raw) {
                bytes += raw.length;
            } else {
                bytes += 32;
            }
        }
        return bytes;
    }

    /**
     * 子流程当前迭代的输入数据集（节点线程内有效）
     *
     * @return 当前迭代输入，可空
     */
    public DataSet getNestedInput() {
        return nestedInput.get();
    }

    /**
     * 设置当前线程的迭代输入（空值表示清除）
     *
     * @param input 迭代输入，可空
     */
    public void setNestedInput(DataSet input) {
        if (input == null) {
            nestedInput.remove();
        } else {
            nestedInput.set(input);
        }
    }

    /**
     * 当前线程的循环迭代上下文（仅循环容器子流程节点可见；主流程为空）
     *
     * @return 迭代上下文，可空
     */
    public LoopIteration getLoopIteration() {
        return loopIteration.get();
    }

    /**
     * 设置当前线程的循环迭代上下文（引擎调用；空值表示清除）
     *
     * @param iteration 迭代上下文，可空
     */
    public void setLoopIteration(LoopIteration iteration) {
        if (iteration == null) {
            loopIteration.remove();
        } else {
            loopIteration.set(iteration);
        }
    }

    /**
     * 表达式求值上下文：变量通道 + 循环容器当前迭代的 item/index（仅循环内部可见，不写入变量通道）。
     * <p>只读懒视图：按 key 逐次查找，不复制变量表；主流程即变量通道本身。</p>
     *
     * @return 求值上下文
     */
    public Map<String, Object> evalVars() {
        LoopIteration iteration = loopIteration.get();
        return iteration == null ? vars : new EvalScope(vars, iteration);
    }

    /**
     * 循环迭代上下文：当前迭代行（可变 Map，内部流程的修改即容器输出行）与迭代序号。
     *
     * @param item  当前迭代行（列名 → 值），可空
     * @param index 迭代序号（从 0 起）
     */
    public record LoopIteration(Map<String, Object> item, int index) {
    }

    /**
     * 循环内表达式求值视图：item/index 优先于变量通道中的同名键，其余键落到变量通道。
     */
    private static final class EvalScope extends AbstractMap<String, Object> {
        /**
         * 变量通道
         */
        private final Map<String, Object> vars;
        /**
         * 迭代上下文
         */
        private final LoopIteration iteration;

        EvalScope(Map<String, Object> vars, LoopIteration iteration) {
            this.vars = vars;
            this.iteration = iteration;
        }

        @Override
        public Object get(Object key) {
            if ("index".equals(key)) {
                return iteration.index();
            }
            if ("item".equals(key) && iteration.item() != null) {
                return iteration.item();
            }
            return vars.get(key);
        }

        @Override
        public boolean containsKey(Object key) {
            if ("index".equals(key)) {
                return true;
            }
            if ("item".equals(key) && iteration.item() != null) {
                return true;
            }
            return vars.containsKey(key);
        }

        /**
         * 完整展开视图（仅在调用方遍历 Map 时构建，求值路径不触发）
         */
        @Override
        public Set<Entry<String, Object>> entrySet() {
            Map<String, Object> merged = new LinkedHashMap<>(vars);
            merged.put("index", iteration.index());
            if (iteration.item() != null) {
                merged.put("item", iteration.item());
            }
            return merged.entrySet();
        }
    }

    /**
     * 当前线程的子流程嵌套深度
     *
     * @return 深度（主流程为 0）
     */
    public int getNestedDepth() {
        return nestedDepth.get();
    }

    /**
     * 设置当前线程的子流程嵌套深度
     *
     * @param depth 深度
     */
    public void setNestedDepth(int depth) {
        nestedDepth.set(depth);
    }

    /**
     * 全部节点产物
     *
     * @return 节点ID → 输出集
     */
    public Map<String, List<DataSet>> nodeResults() {
        return nodeResults;
    }

    /**
     * 按固化白名单获取数据源句柄；未授权直接拒绝（防定义被篡改后越界访问）
     *
     * @param dsRef 数据源名（空=默认数据源）
     * @return 数据源
     */
    public DataSource dataSource(String dsRef) {
        String ref = dsRef == null ? "" : dsRef.trim();
        if (!allowedDataSources.contains(ref)) {
            throw new BusinessException("数据源[" + (ref.isEmpty() ? "默认" : ref) + "]未在流定义中授权，拒绝访问");
        }
        return dataSourceCache.computeIfAbsent(ref, name -> name.isEmpty() ? DbUtils.getDataSource() : DbUtils.getDataSource(name));
    }

    /**
     * 追加运行日志
     *
     * @param message 日志内容
     */
    public void log(String message) {
        appendLog(message);
    }

    /**
     * 追加节点运行日志（内存快照保留节点前缀，正式运行同时经监听器落库）。
     * <p>内存副本受条数/字节上限约束（超限丢弃并计数），落库监听器不受影响、照常收到全量日志。</p>
     *
     * @param nodeId   节点ID
     * @param nodeName 节点显示名
     * @param message  日志内容
     */
    public void log(String nodeId, String nodeName, String message) {
        appendLog("[" + nodeName + "] " + message);
        DataFlowRunListener current = listener;
        if (current != null) {
            current.onLog(nodeId, nodeName, message);
        }
    }

    /**
     * 追加一条日志到内存副本（有界）：条数或字节任一超限即丢弃并计数，
     * 保证试运行结果回显不会因日志洪峰把堆撑爆；丢弃情况由 {@link #logs()} 追加说明行
     *
     * @param line 日志行
     */
    private void appendLog(String line) {
        if (line == null) {
            return;
        }
        int size = utf8Length(line);
        synchronized (logs) {
            if (logs.size() >= MAX_LOG_ENTRIES || logBytes + size > MAX_LOG_BYTES) {
                droppedLogs++;
                return;
            }
            logs.add(line);
            logBytes += size;
        }
    }

    /**
     * 文本 UTF-8 字节长度上界（不分配字节数组：BMP 字符按 1/2/3 字节、代理对按 6 字节上界计）
     *
     * @param text 文本
     * @return 估算字节数
     */
    private static int utf8Length(String text) {
        int bytes = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            bytes += c < 0x80 ? 1 : (c < 0x800 ? 2 : 3);
        }
        return bytes;
    }

    /**
     * 挂接运行监听器（引擎开跑时调用；试运行传空）
     *
     * @param listener 监听器，可空
     */
    public void attachListener(DataFlowRunListener listener) {
        this.listener = listener;
    }

    /**
     * 记录节点预览附加信息（仅节点预览使用）
     *
     * @param key   信息键
     * @param value 信息值，空值不记录
     */
    public void putPreviewAttr(String key, Object value) {
        if (key != null && !key.isBlank() && value != null) {
            previewAttrs.put(key, value);
        }
    }

    /**
     * 运行日志快照：发生过截断时在末尾追加一条说明行（保持 {@code List<String>} 返回类型不变，
     * 调用方无需感知上限，但能看见「不完整」）
     *
     * @return 日志清单
     */
    public List<String> logs() {
        synchronized (logs) {
            if (droppedLogs == 0) {
                return List.copyOf(logs);
            }
            var copy = new ArrayList<String>(logs.size() + 1);
            copy.addAll(logs);
            copy.add("[日志过多已截断] 内存日志上限 " + MAX_LOG_ENTRIES + " 条 / "
                    + (MAX_LOG_BYTES / 1024) + "KB，已丢弃 " + droppedLogs + " 条；完整日志请查看运行记录");
            return List.copyOf(copy);
        }
    }

    /**
     * 请求取消（批次边界生效）
     */
    public void cancel() {
        canceled.set(true);
    }

    /**
     * 是否已请求取消
     *
     * @return 已取消返回 true
     */
    public boolean isCanceled() {
        return canceled.get();
    }

    /**
     * 设置运行级总超时（非正数视为使用默认值，运行不允许无超时）
     *
     * @param millis 超时毫秒数
     */
    public void setRunTimeoutMillis(long millis) {
        this.runTimeoutMillis = millis > 0 ? millis : DEFAULT_RUN_TIMEOUT_MILLIS;
    }

    /**
     * 运行级总超时（毫秒）
     *
     * @return 超时毫秒数（恒为正数）
     */
    public long runTimeoutMillis() {
        return runTimeoutMillis;
    }

    /**
     * 判定运行级超时：到达截止时刻即置取消标记，节点按取消语义在批次边界退出
     *
     * @return 本次调用首次判定超时返回 true（重复调用返回 false，避免重复收口）
     */
    public boolean checkRunTimeout() {
        if (timedOut.get()) {
            return false;
        }
        long timeout = runTimeoutMillis > 0 ? runTimeoutMillis : DEFAULT_RUN_TIMEOUT_MILLIS;
        if (System.currentTimeMillis() - startedAtMillis < timeout) {
            return false;
        }
        if (!timedOut.compareAndSet(false, true)) {
            return false;
        }
        timeoutMessage = "运行超时：已超过 " + (timeout / 1000) + " 秒，已中止全部节点";
        canceled.set(true);
        return true;
    }

    /**
     * 是否已因运行级超时而中止
     *
     * @return 已超时返回 true
     */
    public boolean isTimedOut() {
        return timedOut.get();
    }

    /**
     * 运行级超时原因
     *
     * @return 超时说明，未超时时为 null
     */
    public String timeoutMessage() {
        return timeoutMessage;
    }

    /**
     * 创建节点级上下文（不声明下游）
     *
     * @param nodeId    节点ID
     * @param nodeName  节点名称
     * @param nodeType  节点类型
     * @param props     节点配置
     * @return 节点上下文
     */
    public NodeContext nodeContext(String nodeId, String nodeName, String nodeType, Map<String, Object> props) {
        return nodeContext(nodeId, nodeName, nodeType, props, false);
    }

    /**
     * 创建节点级上下文
     *
     * @param nodeId        节点ID
     * @param nodeName      节点名称
     * @param nodeType      节点类型
     * @param props         节点配置
     * @param hasDownstream 是否存在下游出边
     * @return 节点上下文
     */
    public NodeContext nodeContext(String nodeId, String nodeName, String nodeType, Map<String, Object> props,
                                   boolean hasDownstream) {
        return new NodeContext(this, nodeId, nodeName, nodeType, props, hasDownstream);
    }

    /**
     * 释放指定节点的产物（子流程每次迭代结束后清理，避免循环次数大时产物堆积）
     *
     * @param nodeIds 节点ID清单
     */
    public void releaseProducts(Collection<String> nodeIds) {
        for (String nodeId : nodeIds) {
            List<DataSet> outputs = nodeResults.remove(nodeId);
            if (outputs == null) {
                continue;
            }
            for (DataSet ds : outputs) {
                try {
                    ds.close();
                } catch (Exception ignored) {
                    // 释放失败不影响收尾
                }
            }
        }
    }

    /**
     * 关闭全部节点产物（释放 JDBC 游标），重复调用安全
     */
    public void closeAll() {
        for (List<DataSet> outputs : nodeResults.values()) {
            for (DataSet ds : outputs) {
                try {
                    ds.close();
                } catch (Exception ignored) {
                    // 释放失败不影响收尾
                }
            }
        }
        nodeResults.clear();
    }

    /**
     * 接口输出收集结果
     *
     * @param rowsIn 读取行数
     * @param rows   收集到的返回行（字段已按配置过滤）
     */
    public record ApiOutResult(long rowsIn, List<Map<String, Object>> rows) {
    }

    /**
     * 样例数据落盘回调：由服务层接 PayloadStore（引擎不直接依赖日志存储）。
     */
    @FunctionalInterface
    public interface SampleSink {
        /**
         * 落盘节点样例数据
         *
         * @param nodeId 节点ID
         * @param text   样例文本（JSON）
         * @return 文件ID，落盘失败返回 null
         */
        Long store(String nodeId, String text);
    }

    /**
     * 读取节点主输出数据集（输出端 0）
     *
     * @param nodeId 节点ID
     * @return 主输出数据集，不存在时为 null
     */
    public DataSet mainOutput(String nodeId) {
        List<DataSet> outputs = nodeResults.get(nodeId);
        return outputs == null || outputs.isEmpty() ? null : outputs.get(0);
    }

    /**
     * 当前变量通道的只读 JSON 快照（日志/审计用）
     *
     * @return JSON 文本
     */
    public String varsJson() {
        return JsonUtils.serialize(new LinkedHashMap<>(vars));
    }

    /**
     * 获取 HTTP 访问入口（经宿主网关，统一走平台 HttpSupport，禁自建客户端）
     *
     * @param url URL
     * @return 请求实例（链式配置后 execute）
     */
    public DataflowHttpRequest http(String url) {
        return DataflowGateways.http().get(url);
    }

    /**
     * 按指定请求方法获取 HTTP 访问入口（经宿主网关，统一走平台 HttpSupport，禁自建客户端）
     *
     * @param url    URL
     * @param method 请求方法
     * @return 请求实例（链式配置后 execute）
     */
    public DataflowHttpRequest http(String url, HttpMethodEnum method) {
        return DataflowGateways.http().request(url, method);
    }
}
