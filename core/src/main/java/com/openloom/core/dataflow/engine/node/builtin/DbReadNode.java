package com.openloom.core.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.node.builtin.Props;
import com.easy.query.core.api.client.EasyQueryClient;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.core.dataflow.engine.DfTableColumnsEnricher;
import com.openloom.core.dataflow.engine.DbReadSqlBuilder;
import com.openloom.dataflow.engine.JdbcDataSet;
import com.openloom.dataflow.engine.Materializer;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.utils.SqlTemplateRenderer;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;

import java.sql.*;
import java.util.List;
import java.util.Map;

/**
 * 数据库输入节点：SQL 模板中的 {@code {{ SnEL表达式 }}} 逐个求值为 JDBC 参数绑定执行（值永不拼入 SQL 文本）。
 * <p>安全口径与动态 API 完全一致：单语句只读校验 + 只读连接 + 数据源按流定义固化白名单访问。</p>
 *
 * @since 0.0.1
 */
@Slf4j
@Component
public class DbReadNode implements NodeHandler {
    /**
     * 默认查询超时（秒）
     */
    private static final int DEFAULT_TIMEOUT_SECONDS = 60;

    @Override
    public String type() {
        return "builtin:dbRead";
    }

    @Override
    public String displayName() {
        return "数据库输入";
    }

    @Override
    public String group() {
        return "read";
    }

    @Override
    public String description() {
        return "按数据源执行只读 SQL，SQL 中可用 {{ 表达式 }} 引用上下文变量（参数化绑定防注入）";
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
    public boolean previewable() {
        return true;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                new PropertyField("mode", "读取方式", "select", true,
                        List.of(new PropertyField.PropertyOption(DbReadSqlBuilder.MODE_SQL, "手写 SQL"),
                                new PropertyField.PropertyOption(DbReadSqlBuilder.MODE_TABLE, "选表读取")),
                        DbReadSqlBuilder.MODE_SQL, null, "选表读取按表元数据生成查询，只需勾选列和填写筛选条件"),
                new PropertyField("dsRef", "数据源", "ds-ref", true, List.of(), null, "默认数据源", "流定义中固化的数据源"),
                new PropertyField("tableRef", "选择表", "table", true, List.of(), null, "选择数据源、命名空间与表", null)
                        .withVisibleWhen("mode == 'TABLE'"),
                new PropertyField("columns", "读取列", "column-list", false, List.of(), null,
                        "未勾选=全部列（保存时固化当前列结构）", "从表的真实列清单中勾选")
                        .withVisibleWhen("mode == 'TABLE'"),
                new PropertyField("where", "筛选条件", "textarea", false, List.of(), null,
                        "status = 1 and id = {{ query.id }}", "只填 WHERE 之后的条件文本，可引用 {{ 表达式 }} 变量（参数化绑定）")
                        .withVisibleWhen("mode == 'TABLE'"),
                new PropertyField("sql", "查询SQL", "sql", true, List.of(), null,
                        "select * from t where id = {{ query.id }}", "仅允许只读单语句；{{ }} 内为 SnEL 表达式")
                        .withVisibleWhen("mode == 'SQL'"),
                PropertyField.number("timeoutSeconds", "超时（秒）", DEFAULT_TIMEOUT_SECONDS)
                        .withVisibleWhen("mode == 'SQL'"),
                PropertyField.number("fetchSize", "抓取批量", 500)
                        .withNote("0=一次性读入内存（受平台预算），>0=按该粒度分批拉取；是否真流式取决于数据库驱动"),
                PropertyField.number("maxRows", "最大行数", 0)
        );
    }

    @Override
    public void validate(Map<String, Object> properties) {
        DbReadSqlBuilder.validateConfig(properties);
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) throws Exception {
        long tStart = System.currentTimeMillis();
        String dsRef = ctx.str("dsRef").trim();
        var mode = DbReadSqlBuilder.modeOf(ctx.properties());
        String sql = DbReadSqlBuilder.MODE_TABLE.equals(mode)
                ? DbReadSqlBuilder.buildSelect(dsRef, DbReadSqlBuilder.tableRefOf(ctx.properties()),
                Props.stringList(ctx.properties().get(DfTableColumnsEnricher.PROP_TABLE_COLUMNS)),
                Props.stringList(ctx.properties().get("columns")), ctx.str("where"), ctx.intOf("maxRows", 0))
                : ctx.str("sql");
        EasyQueryClient client = requireClient(dsRef);
        DynamicDatabase dialect = resolveDialectOrNull(client);
        SqlTemplateRenderer.ScanSyntax syntax = SqlTemplateRenderer.syntaxOf(dialect);
        SqlTemplateRenderer.validateText(sql, syntax);
        assertReadOnly(sql, syntax, ctx);
        //预览口径：缺变量按 NULL 绑定并回告；正式运行/试运行仍严格求值
        SqlTemplateRenderer.RenderedSql rendered = ctx.preview()
                ? SqlTemplateRenderer.renderWithNullParams(sql, ctx.evalVars(), syntax, ctx.missingVars())
                : SqlTemplateRenderer.render(sql, ctx.evalVars(), syntax);
        int timeoutSeconds = ctx.intOf("timeoutSeconds", DEFAULT_TIMEOUT_SECONDS);
        int fetchSize = ctx.intOf("fetchSize", 500);
        long maxRows = resolveMaxRows(ctx, client);
        long tRender = System.currentTimeMillis();
        Connection connection = ctx.dataSource(dsRef).getConnection();
        long tConn = System.currentTimeMillis();
        PreparedStatement statement = null;
        ResultSet resultSet = null;
        boolean success = false;
        try {
            try {
                connection.setReadOnly(true);
            } catch (SQLException ignored) {
                // 驱动不支持只读连接时依赖 SQL 分类与账号权限
            }
            if (fetchSize > 0) {
                enablePostgresStreaming(connection);
            }
            statement = connection.prepareStatement(rendered.sql(), ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            if (timeoutSeconds > 0) {
                statement.setQueryTimeout(timeoutSeconds);
            }
            if (fetchSize > 0) {
                statement.setFetchSize(streamFetchSize(dialect, fetchSize));
            }
            if (maxRows > 0) {
                statement.setMaxRows((int) Math.min(maxRows, Integer.MAX_VALUE));
            }
            bindParams(statement, rendered.params());
            resultSet = statement.executeQuery();
            long tExec = System.currentTimeMillis();
            // 性能埋点：SQL 准备/取连接/执行各段耗时（DEBUG 级别按需开启）
            log.debug("[DF-PERF] dbRead node={} prepareSql={}ms conn={}ms exec={}ms fetchSize={} dialect={}",
                    ctx.nodeName(), tRender - tStart, tConn - tRender, tExec - tConn, fetchSize, dialect);
            if (fetchSize > 0) {
                success = true;
                return new DataSet[]{new JdbcDataSet(connection, statement, resultSet, fetchSize, ctx::isCanceled)};
            }
            // fetchSize=0：显式全量物化，受平台物化预算约束（超限抛明确异常，连接由游标关闭归还）
            try (JdbcDataSet cursor = new JdbcDataSet(connection, statement, resultSet)) {
                List<Row> rows = Materializer.collect(cursor, ctx.budget(), ctx.nodeName());
                success = true;
                ctx.reportRows(0, rows.size());
                return new DataSet[]{DataSet.of(cursor.columns(), rows)};
            }
        } finally {
            if (!success) {
                closeQuietly(resultSet);
                closeQuietly(statement);
                closeQuietly(connection);
            }
        }
    }

    /**
     * PostgreSQL 游标流式前提：驱动仅在关闭自动提交时按 fetchSize 分批拉取，否则整表读入内存。
     * <p>本连接为节点私有只读连接，关闭后归还连接池时由连接池重置；只含 SELECT，不提交不影响数据。</p>
     *
     * @param connection 数据库连接
     */
    private void enablePostgresStreaming(Connection connection) {
        try {
            if ("PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
                connection.setAutoCommit(false);
            }
        } catch (SQLException e) {
            log.warn("数据流数据库输入节点关闭 PostgreSQL 自动提交失败，将退化为整表读取: {}", e.getMessage());
        }
    }

    /**
     * 流式抓取批量：MySQL 走 Connector/J 逐行流式（单请求内按行取回），
     * 避免 useCursorFetch 服务端游标的额外 EXECUTE/FETCH 往返；其余方言保持配置值
     *
     * @param dialect   数据源方言（无法识别时为空）
     * @param fetchSize 节点配置的抓取批量（>0）
     * @return 驱动层抓取批量
     */
    private int streamFetchSize(DynamicDatabase dialect, int fetchSize) {
        return dialect == null ? fetchSize : dialect.streamFetchSize(fetchSize);
    }

    /**
     * 解析实际最大行数（数据源上限 / 节点配置 / 试运行取样，取最小非零值；全部为 0 表示不限）
     *
     * @param ctx    节点上下文
     * @param client 数据源客户端
     * @return 最大行数，0=不限
     */
    private long resolveMaxRows(NodeContext ctx, EasyQueryClient client) {
        long limit = 0;
        try {
            limit = client.getRuntimeContext().getQueryConfiguration().getEasyQueryOption().getResultSizeLimit();
        } catch (RuntimeException e) {
            log.debug("读取数据源结果集上限失败，按不限处理: {}", e.getMessage());
        }
        long nodeRows = ctx.intOf("maxRows", 0);
        int sample = ctx.limits().sampleRows();
        long result = Long.MAX_VALUE;
        if (limit > 0) {
            result = Math.min(result, limit);
        }
        if (nodeRows > 0) {
            result = Math.min(result, nodeRows);
        }
        if (sample > 0) {
            result = Math.min(result, sample);
        }
        return result == Long.MAX_VALUE ? 0 : result;
    }

    /**
     * 解析数据源客户端（流定义白名单校验在 ctx.dataSource 内完成）
     *
     * @param dsRef 数据源名（空=默认）
     * @return 客户端
     */
    private EasyQueryClient requireClient(String dsRef) {
        EasyQueryClient client = dsRef.isEmpty() ? DbUtils.getEasyQueryClientNotNull() : DbUtils.getEasyQueryClient(dsRef);
        AssertUtils.notNull(client, "数据源[" + dsRef + "]不存在或未启用");
        return client;
    }

    /**
     * 解析方言（识别失败降级为通用语法，只读校验仍生效）
     *
     * @param client 数据源客户端
     * @return 方言，可空
     */
    private DynamicDatabase resolveDialectOrNull(EasyQueryClient client) {
        try {
            return DynamicDatabase.from(DbUtils.getDbType(client));
        } catch (RuntimeException e) {
            log.warn("数据流数据库输入节点无法识别数据源类型，语法校验降级: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 只读校验
     *
     * @param sql    渲染后的 SQL
     * @param syntax 扫描语法
     * @param ctx    节点上下文
     */
    private void assertReadOnly(String sql, SqlTemplateRenderer.ScanSyntax syntax, NodeContext ctx) {
        if (!SqlTemplateRenderer.isReadOnly(sql, syntax)) {
            throw new BusinessException("数据库输入节点仅允许只读查询语句（节点: " + ctx.nodeName() + "）");
        }
    }

    /**
     * 按占位符顺序绑定参数
     *
     * @param statement 语句
     * @param params    参数值
     * @throws SQLException 绑定失败时
     */
    private void bindParams(PreparedStatement statement, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            Object value = params.get(i);
            if (value == null) {
                statement.setNull(i + 1, Types.NULL);
            } else {
                statement.setObject(i + 1, value);
            }
        }
    }

    /**
     * 静默关闭 JDBC 资源
     *
     * @param closeable 资源
     */
    private void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // 释放失败不影响收尾
        }
    }
}
