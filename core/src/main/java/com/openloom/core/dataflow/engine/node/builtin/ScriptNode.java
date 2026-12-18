package com.openloom.core.dataflow.engine.node.builtin;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.Batch;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.StreamDataSet;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.script.ScriptScene;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.Execable;
import org.noear.liquor.eval.ParamSpec;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Java 脚本节点：用 Java 代码按批处理上游数据。
 * <p>执行契约「批进批出」：每批调用一次脚本（每批一次超时预算），脚本接收本批行与上下文变量，
 * 返回本批输出行（行数可变）；返回 null 表示原样透传本批。输出列恒等于上游列：
 * 脚本只能按已有列名填值，新增列须先在上游「字段映射」中追加空列，出现未知列直接报错。
 * 上游为内存型节点（变量输出/排序/聚合等）时整表作为一批送达，脚本只调用一次。</p>
 * <p>能力面：不额外限制 JDBC/文件/网络（数据流仅超级管理员可编辑），统一经平台
 * {@link OpenloomScripts} 全局入口执行（保留超时与类加载器隔离）。</p>
 * <p>参数与返回按场景区分：主图脚本接收 rows（本批行）并返回 List 或 null；循环容器内部流程不注入 rows，
 * 直接注入 item（当前迭代行）与 index（迭代序号），必须返回当前行 Map（如 return item，作为子图内下游节点的输入）
 * 或 null（本次迭代不输出行）。</p>
 *
 * @since 0.0.1
 */
@Component
@Slf4j
public class ScriptNode implements NodeHandler {

    /**
     * 默认脚本模板
     */
    private static final String DEFAULT_CODE = """
            // 接收上游数据：rows 为本次调用收到的行（List<Map<String,Object>>），batchIndex 为批序号
            // columns 为列结构清单（name/kind/physicalType），vars 可读写
            // 平台能力：db（默认数据源 EasyEntityQuery）、files（文件服务）、log
            // 返回同结构 List<Map<String,Object>> 作为本批输出（行数可变）；返回 null 表示原样输出本批
            // 输出列恒等于上游列：新增字段请在上游「字段映射」追加空列后在此填值，未知列会报错
            // 此模板用于主图；循环容器内部流程参数不同：不注入 rows，直接注入 item（当前行 Map）与 index（迭代序号），
            //   参数为 item / index / columns / vars / db / files / log，必须返回当前行 Map（如 return item）或 null（本次迭代不输出行）
            return rows;
            """;

    @Override
    public String type() {
        return "builtin:script";
    }

    @Override
    public String displayName() {
        return "Java 脚本";
    }

    @Override
    public String group() {
        return "script";
    }

    @Override
    public String description() {
        return "用 Java 代码处理数据：主图按批执行并返回本批输出（null 原样透传）；循环容器内部流程逐行执行，"
                + "注入 item/index，返回当前行 Map 或 null（本次迭代不输出）；输出列恒等于输入列";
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
                new PropertyField("code", "Java 代码", "java-script", true, List.of(), DEFAULT_CODE, null,
                        "主图：按批执行，接收 rows（本次调用收到的行，List<Map>）、batchIndex（批序号）、columns（列结构）、"
                                + "vars（上下文变量，可写）、db（默认数据源 EasyEntityQuery）、files（文件服务）、log；"
                                + "返回 List<Map<String,Object>> 作为本批输出，返回 null 原样输出本批；"
                                + "循环容器内部流程：逐行执行，不注入 rows，直接注入 item（当前行 Map）、index（迭代序号），"
                                + "必须返回当前行 Map（如 return item）或 null（本次迭代不输出行）；"
                                + "输出列恒等于输入列，新增列请在上游「字段映射」追加空列")
                        .withNote("试运行会真实执行脚本（含写库/HTTP/文件副作用）；主图每批一次超时预算，"
                                + "循环容器内部流程每行一次；上游为内存型节点（变量输出/排序/聚合等）时整表作为一批调用一次")
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        if (ctx.nestedDepth() > 0) {
            return new DataSet[]{runLoopIteration(ctx, upstream)};
        }
        List<ColumnSchema> upstreamColumns = upstream.columns();
        Execable execable;
        try {
            execable = compileExecutable(ctx.str("code"), false);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("Java 脚本节点「" + ctx.nodeName() + "」编译失败：" + messageOf(e));
        }
        List<Map<String, Object>> columns = columnViews(upstreamColumns);
        Set<String> known = new HashSet<>(upstreamColumns.size() * 2);
        for (ColumnSchema schema : upstreamColumns) {
            known.add(schema.name());
        }
        // 容器句柄每次运行取一次（容器外为 null，与逐批获取的行为一致）
        final EasyEntityQuery db = defaultEntityQuery();
        final IFileService files = fileService();
        long[] counters = new long[3];
        DataSet result = StreamDataSet.wrap(upstream, upstreamColumns, batches -> new Iterator<>() {
            /**
             * 预取输出批
             */
            private Batch nextBatch;
            /**
             * 是否已到末尾
             */
            private boolean finished;

            /**
             * 逐批执行脚本，跳过空输出批
             */
            private void advance() {
                if (nextBatch != null || finished) {
                    return;
                }
                while (true) {
                    if (!batches.hasNext()) {
                        finished = true;
                        if (counters[2] > 0) {
                            ctx.log("批次完成：共 " + counters[2] + " 批，输入 " + counters[0] + " 行，输出 "
                                    + counters[1] + " 行");
                        }
                        return;
                    }
                    Batch input = batches.next();
                    Batch output = runBatch(ctx, execable, columns, known, upstreamColumns, input, counters, db, files);
                    if (output != null && !output.rows().isEmpty()) {
                        nextBatch = output;
                        return;
                    }
                }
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
        });
        return new DataSet[]{result};
    }

    /**
     * 循环容器内部流程：按当前迭代行执行一次脚本，返回当前行 Map 或 null（不输出行）
     *
     * @param ctx      节点上下文（嵌套深度大于 0）
     * @param upstream 输入数据集（列结构取自此；数据以 item 参数注入）
     * @return 单行或空输出数据集
     */
    private DataSet runLoopIteration(NodeContext ctx, DataSet upstream) {
        List<ColumnSchema> schemas = upstream.columns();
        Execable execable;
        try {
            execable = loopExecable(ctx, ctx.str("code"));
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("Java 脚本节点「" + ctx.nodeName() + "」编译失败：" + messageOf(e));
        }
        ColumnViews views = columnViewsOf(ctx, schemas);
        Map<String, Object> item = loopItem(ctx, upstream, schemas);
        int index = loopIndex(ctx);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("item", item);
        params.put("index", index);
        params.put("columns", views.views());
        params.put("vars", ctx.vars());
        params.put("db", ctx.memo("db", ScriptNode::defaultEntityQuery));
        params.put("files", ctx.memo("files", ScriptNode::fileService));
        params.put("log", log);
        Object result;
        try {
            result = OpenloomScripts.exec(ScriptScene.DATAFLOW, execable, params);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("Java 脚本节点「" + ctx.nodeName() + "」第 " + (index + 1)
                    + " 次迭代执行失败：" + messageOf(e));
        }
        if (result == null) {
            ctx.reportRows(1, 0);
            return DataSet.empty(schemas);
        }
        if (!(result instanceof Map<?, ?> row)) {
            throw new BusinessException("Java 脚本节点「" + ctx.nodeName() + "」循环内部流程必须返回当前行 Map（如 return item）"
                    + "或 null（本次迭代不输出行），实际返回 " + result.getClass().getSimpleName());
        }
        Row out = loopRow(ctx, row, schemas, index, views.known());
        ctx.reportRows(1, 1);
        return DataSet.of(schemas, List.of(out));
    }

    /**
     * 循环内部流程的已编译脚本（运行级缓存：同一次运行内本节点只编译一次，逐行迭代复用）
     *
     * @param ctx  节点上下文
     * @param code 脚本内容
     * @return 可执行脚本
     */
    private static Execable loopExecable(NodeContext ctx, String code) {
        CompiledLoopScript cached = (CompiledLoopScript) ctx.memo("exec",
                () -> new CompiledLoopScript(code, compileExecutable(code, true)));
        return cached.code().equals(code) ? cached.execable() : compileExecutable(code, true);
    }

    /**
     * 脚本可见的列结构视图与已知列名集合（运行级缓存：逐行迭代复用）
     *
     * @param ctx     节点上下文
     * @param schemas 列结构
     * @return 列视图
     */
    private static ColumnViews columnViewsOf(NodeContext ctx, List<ColumnSchema> schemas) {
        ColumnViews cached = (ColumnViews) ctx.memo("columns", () -> ColumnViews.of(schemas));
        return cached.schemas() == schemas ? cached : ColumnViews.of(schemas);
    }

    /**
     * 当前迭代行：取循环容器经迭代通道注入的当前行（同一对象，脚本修改后容器按修改值输出）；
     * 迭代上下文缺失时退化为输入首行
     *
     * @param ctx      节点上下文
     * @param upstream 输入数据集
     * @param schemas  列结构
     * @return 当前行（列名 → 值）
     */
    private static Map<String, Object> loopItem(NodeContext ctx, DataSet upstream, List<ColumnSchema> schemas) {
        Map<String, Object> current = ctx.loopItem();
        if (current != null) {
            return current;
        }
        Map<String, Object> item = new LinkedHashMap<>();
        Iterator<Row> rows = BatchIterators.toRows(upstream);
        if (rows.hasNext()) {
            Row row = rows.next();
            for (int i = 0; i < schemas.size() && i < row.size(); i++) {
                item.put(schemas.get(i).name(), row.get(i));
            }
        }
        return item;
    }

    /**
     * 当前迭代序号（循环容器经迭代通道注入；缺失时为 0）
     *
     * @param ctx 节点上下文
     * @return 迭代序号
     */
    private static int loopIndex(NodeContext ctx) {
        return ctx.loopIndex();
    }

    /**
     * 校验返回 Map 的列并组装输出行（缺列补 null）
     *
     * @param ctx     节点上下文
     * @param row     脚本返回的当前行
     * @param schemas 列结构
     * @param index   迭代序号
     * @param known   已知列名集合
     * @return 输出行
     */
    private static Row loopRow(NodeContext ctx, Map<?, ?> row, List<ColumnSchema> schemas, int index,
                               Set<String> known) {
        for (Object key : row.keySet()) {
            if (key != null && !known.contains(String.valueOf(key))) {
                throw new BusinessException("脚本节点「" + ctx.nodeName() + "」循环第 " + (index + 1)
                        + " 行包含未知列[" + key + "]；新增列请在上游字段映射追加空列");
            }
        }
        Object[] values = new Object[schemas.size()];
        for (int i = 0; i < schemas.size(); i++) {
            values[i] = row.get(schemas.get(i).name());
        }
        return new Row(values);
    }

    /**
     * 执行单批脚本并按上游列恒等组装输出
     *
     * @param ctx       节点上下文
     * @param execable  已编译脚本
     * @param columns   列结构视图（脚本可见）
     * @param known     上游列名集合（输出未知列校验）
     * @param schemas   上游列结构
     * @param input     输入批
     * @param counters  行数/批数累计（[输入行, 输出行, 批数]）
     * @param db        默认数据源句柄（容器外为 null）
     * @param files     文件服务句柄（容器外为 null）
     * @return 输出批（null 结果为原样输入批）
     */
    private Batch runBatch(NodeContext ctx, Execable execable, List<Map<String, Object>> columns,
                           Set<String> known, List<ColumnSchema> schemas, Batch input, long[] counters,
                           EasyEntityQuery db, IFileService files) {
        List<Map<String, Object>> batch = new ArrayList<>(input.size());
        for (Row row : input.rows()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i < schemas.size() && i < row.size(); i++) {
                map.put(schemas.get(i).name(), row.get(i));
            }
            batch.add(map);
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("rows", batch);
        params.put("batchIndex", input.number());
        params.put("columns", columns);
        params.put("vars", ctx.vars());
        params.put("db", db);
        params.put("files", files);
        params.put("log", log);
        Object result;
        try {
            result = OpenloomScripts.exec(ScriptScene.DATAFLOW, execable, params);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("Java 脚本节点「" + ctx.nodeName() + "」第 " + input.number()
                    + " 批执行失败：" + messageOf(e));
        }
        counters[0] += input.size();
        counters[2]++;
        if (result == null) {
            counters[1] += input.size();
            logBatch(ctx, input, input.size(), counters);
            ctx.reportRows(counters[0], counters[1]);
            return input;
        }
        if (!(result instanceof List<?> output)) {
            throw new BusinessException("Java 脚本节点「" + ctx.nodeName() + "」第 " + input.number()
                    + " 批必须返回 List<Map<String,Object>> 或 null，实际返回 " + result.getClass().getSimpleName());
        }
        List<Row> outRows = new ArrayList<>(output.size());
        for (int index = 0; index < output.size(); index++) {
            Object item = output.get(index);
            if (!(item instanceof Map<?, ?> raw)) {
                throw new BusinessException("Java 脚本节点「" + ctx.nodeName() + "」第 " + input.number()
                        + " 批第 " + (index + 1) + " 行必须是 Map（列名 → 值），实际为 "
                        + (item == null ? "null" : item.getClass().getSimpleName()));
            }
            for (Object key : raw.keySet()) {
                if (key != null && !known.contains(String.valueOf(key))) {
                    throw new BusinessException("脚本节点「" + ctx.nodeName() + "」第 " + input.number()
                            + " 批第 " + (index + 1) + " 行包含未知列[" + key + "]；新增列请在上游字段映射追加空列");
                }
            }
            Object[] values = new Object[schemas.size()];
            for (int i = 0; i < schemas.size(); i++) {
                values[i] = raw.get(schemas.get(i).name());
            }
            outRows.add(new Row(values));
        }
        counters[1] += outRows.size();
        logBatch(ctx, input, outRows.size(), counters);
        ctx.reportRows(counters[0], counters[1]);
        return new Batch(input.number(), outRows);
    }

    /**
     * 批次日志：前 20 批逐批记录，之后每 50 批记一条累计，避免大批量挤占运行日志上限
     *
     * @param ctx      节点上下文
     * @param input    输入批
     * @param outRows  本批输出行数
     * @param counters 行数/批数累计（[输入行, 输出行, 批数]）
     */
    private void logBatch(NodeContext ctx, Batch input, long outRows, long[] counters) {
        long batchNo = input.number() + 1;
        if (batchNo <= 20) {
            ctx.log("第 " + batchNo + " 批：输入 " + input.size() + " 行，输出 " + outRows + " 行");
        } else if (batchNo % 50 == 0) {
            ctx.log("第 21~" + batchNo + " 批累计：输入 " + counters[0] + " 行，输出 " + counters[1] + " 行");
        }
    }

    @Override
    public void validate(Map<String, Object> properties) {
        validate(properties, false);
    }

    @Override
    public void validate(Map<String, Object> properties, boolean nested) {
        String code = properties == null ? "" : String.valueOf(properties.getOrDefault("code", ""));
        if (code.isBlank()) {
            throw new BusinessException("Java 脚本节点必须填写代码");
        }
        try {
            compileExecutable(code, nested);
        } catch (Exception e) {
            throw new BusinessException("Java 脚本语法错误：" + messageOf(e));
        }
    }

    /**
     * 编译脚本：主图与循环容器内部流程使用不同的参数与返回契约，保存校验（compile）与执行（exec）同口径
     *
     * @param code   脚本内容
     * @param nested 是否位于循环容器内部流程
     * @return 可执行脚本
     */
    private static Execable compileExecutable(String code, boolean nested) {
        return OpenloomScripts.compile(nested ? buildLoopCodeSpec(code) : buildCodeSpec(code));
    }

    /**
     * 构建主图脚本代码声明：接收本批行，返回 List 或 null
     *
     * @param code 脚本内容
     * @return 代码声明
     */
    private static CodeSpec buildCodeSpec(String code) {
        return new CodeSpec(code).imports(List.class, Map.class).parameters(
                new ParamSpec("rows", "List<Map<String, Object>>"),
                new ParamSpec("batchIndex", "Long"),
                new ParamSpec("columns", "List<Map<String, Object>>"),
                new ParamSpec("vars", "Map<String, Object>"),
                new ParamSpec("db", EasyEntityQuery.class),
                new ParamSpec("files", IFileService.class),
                new ParamSpec("log", Logger.class)).returnType(List.class);
    }

    /**
     * 构建循环容器内部流程脚本代码声明：注入当前迭代行与序号，返回当前行 Map 或 null
     *
     * @param code 脚本内容
     * @return 代码声明
     */
    private static CodeSpec buildLoopCodeSpec(String code) {
        return new CodeSpec(code).imports(List.class, Map.class).parameters(
                new ParamSpec("item", "Map<String, Object>"),
                new ParamSpec("index", "Integer"),
                new ParamSpec("columns", "List<Map<String, Object>>"),
                new ParamSpec("vars", "Map<String, Object>"),
                new ParamSpec("db", EasyEntityQuery.class),
                new ParamSpec("files", IFileService.class),
                new ParamSpec("log", Logger.class)).returnType(Map.class);
    }

    /**
     * 列结构转脚本可见的 Map 清单
     *
     * @param columns 列结构
     * @return 列视图（name/kind/physicalType）
     */
    private static List<Map<String, Object>> columnViews(List<ColumnSchema> columns) {
        List<Map<String, Object>> views = new ArrayList<>(columns.size());
        for (ColumnSchema column : columns) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("name", column.name());
            view.put("kind", column.kind().name());
            view.put("physicalType", column.physicalType());
            views.add(view);
        }
        return views;
    }

    /**
     * 循环内部流程的已编译脚本（按脚本内容校验缓存是否仍适用）
     *
     * @param code     脚本内容
     * @param execable 已编译脚本
     */
    private record CompiledLoopScript(String code, Execable execable) {
    }

    /**
     * 列结构视图与已知列名集合（按列结构引用校验缓存是否仍适用）
     *
     * @param schemas 列结构
     * @param views   脚本可见的列视图
     * @param known   已知列名集合
     */
    private record ColumnViews(List<ColumnSchema> schemas, List<Map<String, Object>> views, Set<String> known) {

        /**
         * 按列结构构建视图与已知列名集合
         *
         * @param schemas 列结构
         * @return 列视图
         */
        static ColumnViews of(List<ColumnSchema> schemas) {
            Set<String> known = new HashSet<>(schemas.size() * 2);
            for (ColumnSchema schema : schemas) {
                known.add(schema.name());
            }
            return new ColumnViews(schemas, columnViews(schemas), known);
        }
    }

    /**
     * 默认数据源句柄（容器外或未配置默认数据源时为 null，脚本不使用 db 时不受影响）
     *
     * @return 数据源句柄，可为 null
     */
    private static EasyEntityQuery defaultEntityQuery() {
        try {
            return DbUtils.getEasyEntityQuery();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 文件服务句柄（容器外取不到时为 null）
     *
     * @return 文件服务，可为 null
     */
    private static IFileService fileService() {
        try {
            return Solon.context().getBean(IFileService.class);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 异常信息（空消息时回退类名）
     *
     * @param e 异常
     * @return 信息文本
     */
    private static String messageOf(Throwable e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
