package com.openloom.core.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.node.builtin.Props;
import com.openloom.dataflow.engine.node.builtin.RowContexts;
import com.openloom.dataflow.engine.node.builtin.Templates;
import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.kernel.http.HttpResult;
import com.openloom.dataflow.spi.DataflowHttpRequest;
import org.noear.solon.annotation.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * API输出节点：逐行渲染请求体/地址调用外部接口（POST/PUT/DELETE），支持并发、重试与失败策略。
 * <p>试运行（dry-run）只渲染首行样本并记录，真实不发送；写节点在引擎侧全局串行获得许可。</p>
 *
 * @since 0.0.1
 */
@Component
public class ApiWriteNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:apiWrite";
    }

    @Override
    public String displayName() {
        return "API输出";
    }

    @Override
    public String group() {
        return "write";
    }

    @Override
    public String description() {
        return "按行调用外部 HTTP 接口（POST/PUT/DELETE）；请求地址/请求头/请求体可用 {{ 表达式 }} 引用列值";
    }

    @Override
    public int inputArity() {
        return 1;
    }

    @Override
    public int outputArity() {
        return 0;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                new PropertyField("url", "请求地址", "string", true, List.of(), null,
                        "https://host/api/items/{{ id }}", "支持 {{ 表达式 }}，可引用列名与 row.列名"),
                PropertyField.select("method", "请求方法", List.of(
                        new PropertyField.PropertyOption("POST", "POST"),
                        new PropertyField.PropertyOption("PUT", "PUT"),
                        new PropertyField.PropertyOption("DELETE", "DELETE"))),
                new PropertyField("headers", "请求头", "kv-list", false, List.of(), null,
                        "{\"Content-Type\":\"application/json\"}", "键值对，值支持 {{ 表达式 }}"),
                new PropertyField("bodyTemplate", "请求体模板", "json-template", false, List.of(), null,
                        "{\"id\":{{ id }},\"name\":\"{{ name }}\"}", "JSON 文本模板；行级求值，支持键值行或正文编辑"),
                PropertyField.number("concurrency", "并发数", 1),
                PropertyField.number("retry", "失败重试次数", 0),
                PropertyField.bool("failFast", "首错即停", true),
                PropertyField.number("timeoutSeconds", "超时（秒）", 30)
        );
    }

    @Override
    public String writeMutexKey(Map<String, Object> properties) {
        Map<String, Object> props = properties == null ? Map.of() : properties;
        String url = String.valueOf(props.getOrDefault("url", "")).trim();
        if (url.isEmpty()) {
            return null;
        }
        // 地址模板含 {{ 变量 }}：只取静态前缀解析主机；变量出现在主机位置时无法确定目标
        int placeholder = url.indexOf("{{");
        String prefix = placeholder >= 0 ? url.substring(0, placeholder) : url;
        try {
            URI uri = URI.create(prefix);
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                return "";
            }
            return "api|" + uri.getScheme() + "://" + host + ":" + uri.getPort();
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) throws Exception {
        DataSet upstream = inputs.getFirst();
        List<ColumnSchema> columns = upstream.columns();
        Map<String, Integer> index = RowContexts.indexOf(columns);
        Map<String, String> headers = Props.stringMap(ctx.properties().get("headers"));
        Iterator<Row> iterator = BatchIterators.toRows(upstream);
        int concurrency = Math.min(8, Math.max(1, ctx.intOf("concurrency", 1)));
        int maxRetry = Math.max(0, ctx.intOf("retry", 0));
        boolean failFast = ctx.bool("failFast", true);
        int timeout = Math.max(1, ctx.intOf("timeoutSeconds", 30));
        if (ctx.dryRun()) {
            long count = 0;
            while (iterator.hasNext()) {
                Row row = iterator.next();
                count++;
                if (count == 1) {
                    Map<String, Object> rowVars = RowContexts.of(ctx.evalVars(), index, columns, row);
                    ctx.log("试运行样例请求：" + ctx.str("method").toUpperCase() + " "
                            + Templates.render(ctx.str("url"), rowVars) + " 请求体="
                            + Templates.render(ctx.str("bodyTemplate"), rowVars));
                }
            }
            ctx.reportRows(count, 0);
            return new DataSet[0];
        }
        AtomicLong total = new AtomicLong();
        AtomicLong written = new AtomicLong();
        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        // 共享失败标记：任一 worker 首错即置位，其余 worker 每轮先检查，不再发起新请求
        AtomicReference<RuntimeException> firstError = new AtomicReference<>();
        Runnable consume = () -> {
            while (true) {
                RuntimeException fatal = firstError.get();
                if (fatal != null) {
                    return;
                }
                if (ctx.isCanceled()) {
                    return;
                }
                Row row;
                //并发消费同一游标：取行必须在锁内完成，避免多线程读取 JDBC 迭代器
                synchronized (iterator) {
                    if (!iterator.hasNext()) {
                        return;
                    }
                    row = iterator.next();
                }
                long lineNo = total.incrementAndGet();
                try {
                    send(ctx, columns, index, headers, row, maxRetry, timeout);
                    written.incrementAndGet();
                } catch (RuntimeException e) {
                    String message = "第 " + lineNo + " 行写入失败：" + e.getMessage();
                    errors.add(message);
                    if (failFast) {
                        // 置位后立即退出本 worker；其它 worker 下一轮取行前看到标记即停止
                        firstError.compareAndSet(null, new BusinessException(message));
                        return;
                    }
                }
            }
        };
        if (concurrency == 1) {
            consume.run();
        } else {
            ExecutorService pool = Executors.newFixedThreadPool(concurrency);
            try {
                List<Future<?>> futures = new ArrayList<>(concurrency);
                for (int i = 0; i < concurrency; i++) {
                    futures.add(pool.submit(consume));
                }
                for (Future<?> future : futures) {
                    try {
                        future.get();
                    } catch (ExecutionException e) {
                        Throwable cause = e.getCause();
                        firstError.compareAndSet(null, cause instanceof RuntimeException runtime
                                ? runtime : new BusinessException(cause.getMessage()));
                    } catch (CancellationException e) {
                        // 首错后其余 Future 被取消：错误以共享标记为准
                        break;
                    }
                    if (firstError.get() != null) {
                        // 首错后立即中断仍在阻塞发送的 worker，阻止继续对外发起请求
                        pool.shutdownNow();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BusinessException("API写入被中断");
            } finally {
                pool.shutdownNow();
            }
        }
        RuntimeException failure = firstError.get();
        if (failure != null) {
            throw new BusinessException("API写入已按首错即停中止（已取行 1~" + total.get()
                    + "，其中成功写出 " + written.get() + " 行，其余行未再发送）：" + failure.getMessage());
        }
        ctx.reportRows(total.get(), written.get());
        if (!errors.isEmpty()) {
            throw new BusinessException("API写入存在失败行 " + errors.size() + " 条，行号区间 1~"
                    + total.get() + "，首条：" + errors.getFirst());
        }
        ctx.log("API写入完成：共 " + total.get() + " 行");
        return new DataSet[0];
    }

    /**
     * 发送单行请求（含重试）
     *
     * @param ctx      节点上下文
     * @param columns  列结构
     * @param index    列名 → 列下标（handle 级复用）
     * @param headers  请求头（handle 级一次解析）
     * @param row      当前行
     * @param maxRetry 最大重试次数
     * @param timeout  超时秒数
     */
    private void send(NodeContext ctx, List<ColumnSchema> columns, Map<String, Integer> index,
                      Map<String, String> headers, Row row, int maxRetry, int timeout) {
        Map<String, Object> rowVars = RowContexts.of(ctx.evalVars(), index, columns, row);
        String url = Templates.render(ctx.str("url"), rowVars);
        String method = ctx.str("method").isBlank() ? "POST" : ctx.str("method").toUpperCase();
        String body = Templates.render(ctx.str("bodyTemplate"), rowVars);
        RuntimeException last = null;
        for (int attempt = 0; attempt <= maxRetry; attempt++) {
            try {
                DataflowHttpRequest request = ctx.http(url, HttpMethodEnum.valueOf(method));
                headers.forEach((name, value) -> request.header(name, Templates.render(value, rowVars)));
                if (!body.isBlank()) {
                    request.jsonBody(body);
                }
                request.client(builder -> builder
                        .connectTimeout(timeout, TimeUnit.SECONDS)
                        .readTimeout(timeout, TimeUnit.SECONDS)
                        .callTimeout(timeout, TimeUnit.SECONDS));
                HttpResult result = request.executeResult();
                if (result.successful()) {
                    return;
                }
                last = new BusinessException("HTTP " + result.statusCode());
            } catch (RuntimeException e) {
                last = e instanceof BusinessException business ? business : new BusinessException(e.getMessage());
            }
        }
        throw last == null ? new BusinessException("请求失败") : last;
    }
}
