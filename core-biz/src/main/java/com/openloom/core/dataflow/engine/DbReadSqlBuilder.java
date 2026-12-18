package com.openloom.core.dataflow.engine;

import com.openloom.dataflow.engine.node.builtin.TableRefs;
import com.easy.query.core.api.client.EasyQueryClient;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.utils.SqlTemplateRenderer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 数据库输入节点的「选表读取」SQL 构建器（纯函数，实际执行仍走 core 模块数据库输入节点的参数化绑定与只读校验）。
 * <p>安全口径：表名与列名 100% 来自数据库元数据并按方言引用标识符拼接，用户只提供 WHERE 片段文本；
 * 拼出的整条语句在执行前仍经 {@link SqlTemplateRenderer#validateText} 与只读分类兜底，任何写语义一律拒绝。</p>
 *
 * @since 0.0.1
 */
public final class DbReadSqlBuilder {
    /**
     * 读取方式：手写 SQL
     */
    public static final String MODE_SQL = "SQL";
    /**
     * 读取方式：选表读取
     */
    public static final String MODE_TABLE = "TABLE";

    private DbReadSqlBuilder() {
    }

    /**
     * 表定位（目录/模式/表名，按选表控件的命名空间选择结果）
     *
     * @param catalog 目录名，可空
     * @param schema  模式名，可空
     * @param table   表名
     */
    public record TableRef(String catalog, String schema, String table) {

        /**
         * 是否未选择表
         *
         * @return 未选择返回 true
         */
        public boolean empty() {
            return table == null || table.isBlank();
        }
    }

    /**
     * 读取节点的读取方式（老图无 mode 按手写 SQL 处理）
     *
     * @param properties 节点配置
     * @return SQL / TABLE
     */
    public static String modeOf(Map<String, Object> properties) {
        Object value = properties == null ? null : properties.get("mode");
        var mode = value == null || String.valueOf(value).isBlank()
                ? MODE_SQL : String.valueOf(value).trim().toUpperCase(Locale.ROOT);
        if (!MODE_SQL.equals(mode) && !MODE_TABLE.equals(mode)) {
            throw new BusinessException("数据库输入节点读取方式不支持: " + mode);
        }
        return mode;
    }

    /**
     * 解析选表配置（支持 Map 与 JSON 文本、纯字符串，忽略展示用字段）
     *
     * @param properties 节点配置
     * @return 表定位（未配置时各字段为 null）
     */
    public static TableRef tableRefOf(Map<String, Object> properties) {
        var ref = TableRefs.of(properties, "tableRef");
        return new TableRef(ref.catalog(), ref.schema(), ref.table());
    }

    /**
     * 校验读取配置（保存/试运行前调用；必填项由属性 schema 规则拦截，这里只做 WHERE/SQL 文本的语法与安全校验）
     *
     * @param properties 节点配置
     */
    public static void validateConfig(Map<String, Object> properties) {
        var mode = modeOf(properties);
        if (MODE_TABLE.equals(mode)) {
            var where = textOf(properties.get("where"));
            if (!where.isEmpty()) {
                SqlTemplateRenderer.validateText(where);
            }
            return;
        }
        var sql = textOf(properties == null ? null : properties.get("sql"));
        if (!sql.isEmpty()) {
            SqlTemplateRenderer.validateText(sql);
        }
    }

    /**
     * 构建选表读取的 SELECT 语句（列名取设计态固化的列结构快照，按方言引用；行数上限按方言语法收敛）
     *
     * @param dsRef        数据源名（空=默认数据源）
     * @param ref          表定位
     * @param tableColumns 设计态固化的列结构快照（真实大小写、物理列序；缺失时拒绝构建）
     * @param columns      勾选列名（空=全部列）
     * @param where        WHERE 片段（可空，可含 {{ }} 变量）
     * @param maxRows      行数上限（0/空=不限）
     * @return SELECT 语句
     * @throws BusinessException 快照缺失、勾选列不在快照或配置不合法时抛出
     */
    public static String buildSelect(String dsRef, TableRef ref, List<String> tableColumns, List<String> columns,
                                     String where, Integer maxRows) {
        //先做表定位与列快照校验，再解析数据源方言：配置错误不依赖数据源可用性
        var selected = selectedColumns(ref, tableColumns, columns);
        var dialect = dialectOf(dsRef);
        var tableName = DynamicTableFacade.resolveTableName(dsRef, ref.catalog(), ref.schema(), ref.table());
        return render(dialect, tableName, selected, where, maxRows);
    }

    /**
     * 构建选表读取的 SELECT 语句（方言与表引用显式传入，供执行与测试共用）
     *
     * @param dialect      数据库方言
     * @param tableName    已按方言限定的表引用
     * @param ref          表定位
     * @param tableColumns 设计态固化的列结构快照
     * @param columns      勾选列名（空=全部列）
     * @param where        WHERE 片段（可空）
     * @param maxRows      行数上限（0/空=不限）
     * @return SELECT 语句
     */
    public static String buildSelect(DynamicDatabase dialect, String tableName, TableRef ref, List<String> tableColumns,
                              List<String> columns, String where, Integer maxRows) {
        return render(dialect, tableName, selectedColumns(ref, tableColumns, columns), where, maxRows);
    }

    /**
     * 校验表定位与列结构快照，并把勾选列解析为快照中的真实列名
     *
     * @param ref          表定位
     * @param tableColumns 设计态固化的列结构快照
     * @param columns      勾选列名（空=全部列）
     * @return 读取列（真实大小写、按快照顺序或勾选顺序）
     */
    static List<String> selectedColumns(TableRef ref, List<String> tableColumns, List<String> columns) {
        AssertUtils.notNull(ref, "未选择要读取的表");
        if (ref.empty()) {
            throw new BusinessException("未选择要读取的表");
        }
        var snapshot = new ArrayList<String>();
        if (tableColumns != null) {
            for (String name : tableColumns) {
                if (name != null && !name.isBlank()) {
                    snapshot.add(name.trim());
                }
            }
        }
        if (snapshot.isEmpty()) {
            throw new BusinessException("表[" + ref.table() + "]缺少列结构快照，请在设计器中重新选择表并保存后发布");
        }
        var nameMap = new LinkedHashMap<String, String>();
        for (var name : snapshot) {
            nameMap.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
        }
        var selected = new ArrayList<String>();
        if (columns != null) {
            for (var requested : columns) {
                if (requested == null || requested.isBlank()) {
                    continue;
                }
                var real = nameMap.get(requested.trim().toLowerCase(Locale.ROOT));
                if (real == null) {
                    throw new BusinessException("表[" + ref.table() + "]列结构已变更，不存在列[" + requested.trim()
                            + "]，请在设计器中重新选择列并保存后发布");
                }
                selected.add(real);
            }
        }
        if (selected.isEmpty()) {
            selected.addAll(snapshot);
        }
        return selected;
    }

    /**
     * 拼接 SELECT 文本（列名按方言引用；行数上限按方言语法：SQL Server 用 TOP，Oracle/达梦/DB2 用 FETCH FIRST，其余 LIMIT）
     *
     * @param dialect   数据库方言
     * @param tableName 已按方言限定的表引用
     * @param selected  读取列（真实列名）
     * @param where     WHERE 片段（可空）
     * @param maxRows   行数上限（0/空=不限）
     * @return SELECT 语句
     */
    static String render(DynamicDatabase dialect, String tableName, List<String> selected, String where,
                         Integer maxRows) {
        var selectList = selected.stream().map(dialect::quote).collect(Collectors.joining(", "));
        int limit = maxRows == null ? 0 : Math.max(maxRows, 0);
        var sql = new StringBuilder("select ");
        if (limit > 0 && dialect.topRowLimitSupported()) {
            sql.append("top ").append(limit).append(" ");
        }
        sql.append(selectList).append(" from ").append(tableName);
        if (where != null && !where.isBlank()) {
            sql.append(" where ").append(where.trim());
        }
        if (limit > 0 && !dialect.topRowLimitSupported()) {
            sql.append(dialect.rowLimitSuffix(limit));
        }
        return sql.toString();
    }

    /**
     * 解析数据源方言（供节点复用；数据源不存在直接报错）
     *
     * @param dsRef 数据源名（空=默认数据源）
     * @return 方言
     */
    public static DynamicDatabase dialectOf(String dsRef) {
        EasyQueryClient client = dsRef == null || dsRef.isEmpty()
                ? DbUtils.getEasyQueryClientNotNull() : DbUtils.getEasyQueryClient(dsRef);
        AssertUtils.notNull(client, "数据源[" + dsRef + "]不存在或未启用");
        return DynamicDatabase.from(DbUtils.getDbType(client));
    }

    /**
     * 配置值转去空白文本（null → 空串）
     *
     * @param value 配置值
     * @return 文本
     */
    private static String textOf(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
