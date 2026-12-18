package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicIndex;
import com.openloom.core.kernel.dynamicTable.IndexCapability;
import com.openloom.core.kernel.dynamicTable.LengthUnit;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;
import com.openloom.core.kernel.dynamicTable.VarcharLimit;
import com.openloom.core.utils.SqlTemplateRenderer;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 方言公共基类：承载与数据库无关的通用算法（写死物理类型优先、默认长度/精度、STRING 超长降级、
 * DDL 拼装循环、字面量归一）与 ANSI 默认取值；具体方言只覆盖差异点（protected 钩子方法）。
 * <p>ANSI 默认值即原 {@code DynamicDatabase} 各 switch 的 default 分支，保证 SQL92 兜底行为不变。</p>
 */
public abstract class AbstractSqlDialect implements SqlDialect {

    @Override
    public String quote(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    @Override
    public String escapeLiteral(String text) {
        return text.replace("'", "''");
    }

    @Override
    public String columnType(DynamicColumn col) {
        //写死物理类型优先于语义类型翻译
        if (StringUtils.isNotEmpty(col.getDbType())) {
            return col.getDbType();
        }
        var len = col.getLength() == null ? 255 : col.getLength();
        var precision = col.getLength() == null ? 18 : col.getLength();
        var scale = col.getScale() == null ? 2 : col.getScale();
        return switch (col.getKind()) {
            case ID -> idType();
            case INT -> intType();
            case DECIMAL -> decimalType(precision, scale);
            case STRING -> varcharLimit().exceeds(len) ? longTextType() : stringType(len);
            case LONG_TEXT -> longTextType();
            case DATE -> dateType();
            case TIME -> timeType();
            case DATETIME -> datetimeType(col.getLength());
            case BOOLEAN -> booleanType();
            case AUTO -> throw new ArgumentException("列[" + col.getName() + "]未指定物理类型，kind/dbType 需二选一");
        };
    }

    @Override
    public List<String> createTableSql(String table, @Nullable String tableComment, List<DynamicColumn> columns) {
        var statements = new ArrayList<String>();
        var cols = new ArrayList<>(columns);
        if (requiresLeadingTimestamp()) {
            for (int i = 0; i < cols.size(); i++) {
                if (cols.get(i).getKind() == DynamicColumnKind.DATETIME) {
                    if (i > 0) {
                        cols.addFirst(cols.remove(i));
                    }
                    break;
                }
            }
        }
        var sb = new StringBuilder("create table ").append(quote(table)).append(" (");
        for (int i = 0; i < cols.size(); i++) {
            var col = cols.get(i);
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(quote(col.getName())).append(" ").append(columnType(col));
            if (columnDefaultSupported() && StringUtils.isNotEmpty(col.getDefaultValue())) {
                sb.append(" default ").append(col.getDefaultValue());
            }
            if (columnNotNullSupported() && col.isNotNull()) {
                sb.append(" not null");
            }
            if (inlinePk() && col.isPrimaryKey()) {
                sb.append(" primary key");
            }
            if (tableInlineColumnComment() && StringUtils.isNotEmpty(col.getComment())) {
                sb.append(" comment '").append(escapeLiteral(col.getComment())).append("'");
            }
        }
        sb.append(")");
        if (mergeTreeEngine()) {
            var pk = columns.stream().filter(DynamicColumn::isPrimaryKey).findFirst();
            sb.append(" engine = MergeTree order by ").append(pk.map(c -> quote(c.getName())).orElse("tuple()"));
        }
        if (tableInlineColumnComment() && StringUtils.isNotEmpty(tableComment)) {
            sb.append(inlineTableCommentClause(escapeLiteral(tableComment)));
        }
        statements.add(sb.toString());
        if (commentOnSupported()) {
            if (StringUtils.isNotEmpty(tableComment)) {
                statements.add("comment on table " + quote(table) + " is '" + escapeLiteral(tableComment) + "'");
            }
            for (var col : columns) {
                if (StringUtils.isNotEmpty(col.getComment())) {
                    statements.add("comment on column " + quote(table) + "." + quote(col.getName())
                            + " is '" + escapeLiteral(col.getComment()) + "'");
                }
            }
        }
        return statements;
    }

    @Override
    public String addColumnSql(String table, DynamicColumn col) {
        var suffix = new StringBuilder();
        if (columnDefaultSupported() && StringUtils.isNotEmpty(col.getDefaultValue())) {
            suffix.append(" default ").append(col.getDefaultValue());
        }
        if (columnNotNullSupported() && col.isNotNull()) {
            suffix.append(" not null");
        }
        if (addColumnInlineComment() && StringUtils.isNotEmpty(col.getComment())) {
            suffix.append(" comment '").append(escapeLiteral(col.getComment())).append("'");
        }
        var definition = quote(col.getName()) + " " + columnType(col) + suffix;
        if (addColumnParenthesized()) {
            return "alter table " + quote(table) + " add (" + definition + ")";
        }
        if (addColumnWithoutColumnKeyword()) {
            return "alter table " + quote(table) + " add " + definition;
        }
        return "alter table " + quote(table) + " add column " + definition;
    }

    @Override
    public @Nullable String columnCommentSql(String table, DynamicColumn col) {
        if (StringUtils.isEmpty(col.getComment()) || !commentOnSupported()) {
            return null;
        }
        return "comment on column " + quote(table) + "." + quote(col.getName())
                + " is '" + escapeLiteral(col.getComment()) + "'";
    }

    @Override
    public @Nullable String modifyColumnSql(String table, DynamicColumn col) {
        return null;
    }

    @Override
    public @Nullable String setNotNullSql(String table, DynamicColumn col) {
        return "alter table " + quote(table) + " alter column " + quote(col.getName()) + " set not null";
    }

    @Override
    public @Nullable String addPrimaryKeySql(String table, List<String> columns) {
        if (columns == null || columns.isEmpty() || !addPrimaryKeySupported()) {
            return null;
        }
        var cols = String.join(", ", columns.stream().map(this::quote).toList());
        return "alter table " + quote(table) + " add constraint " + quote(table + "_pk") + " primary key (" + cols + ")";
    }

    @Override
    public @Nullable String renameTableSql(String table, String newTable) {
        if (StringUtils.isEmpty(newTable) || newTable.equals(table) || !renameTableSupported()) {
            return null;
        }
        return "alter table " + quote(table) + " rename to " + quote(newTable);
    }

    @Override
    public @Nullable String alterTableCommentSql(String table, @Nullable String comment) {
        if (StringUtils.isEmpty(comment) || !alterTableCommentSupported()) {
            return null;
        }
        return "comment on table " + quote(table) + " is '" + escapeLiteral(comment) + "'";
    }

    @Override
    public @Nullable List<String> createViewSql(String view, String selectSql) {
        return viewSupported() ? List.of("create view " + quote(view) + " as " + selectSql) : null;
    }

    @Override
    public String dropViewSql(String view) {
        return "drop view " + quote(view);
    }

    @Override
    public String booleanTrueLiteral() {
        return numericBooleanLiteral() ? "1" : "true";
    }

    @Override
    public String booleanFalseLiteral() {
        return numericBooleanLiteral() ? "0" : "false";
    }

    @Override
    public String sqlLiteral(DynamicColumnKind kind, @Nullable Object value) {
        if (value == null) {
            throw new ArgumentException("常量值不能为空（空值应使用 nullLiteral）");
        }
        return switch (kind) {
            case STRING, LONG_TEXT -> "'" + escapeLiteral(String.valueOf(value)) + "'";
            case ID, INT -> numericLiteral(value, "[+-]?\\d{1,19}", "整数常量");
            case DECIMAL -> numericLiteral(value, "[+-]?\\d{1,19}(\\.\\d{1,18})?", "数值常量");
            case BOOLEAN -> booleanLiteral(value);
            case DATE, DATETIME -> {
                var text = String.valueOf(value);
                yield ansiDateTimeLiteral()
                        ? (kind == DynamicColumnKind.DATE ? "date '" + text + "'" : "timestamp '" + text + "'")
                        : "'" + escapeLiteral(text) + "'";
            }
            case TIME -> "'" + escapeLiteral(String.valueOf(value)) + "'";
            case AUTO -> throw new ArgumentException("占位类型AUTO不能生成SQL字面量");
        };
    }

    @Override
    public String nullLiteral(DynamicColumn col) {
        return castNullLiteral() ? "cast(null as " + columnType(col) + ")" : "null";
    }

    @Override
    public @Nullable String createIndexSql(String table, DynamicIndex index) {
        if (!indexCapability().indexSupported()) {
            return null;
        }
        var sb = new StringBuilder("create ");
        if (index.isUnique()) {
            sb.append("unique ");
        }
        sb.append("index ").append(quote(index.getName())).append(" on ").append(quote(table)).append(" (");
        for (int i = 0; i < index.getColumns().size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(quote(index.getColumns().get(i)));
        }
        sb.append(")");
        if (inlineIndexComment() && StringUtils.isNotEmpty(index.getComment())) {
            sb.append(" comment '").append(escapeLiteral(index.getComment())).append("'");
        }
        return sb.toString();
    }

    @Override
    public @Nullable String indexCommentSql(String table, DynamicIndex index) {
        if (StringUtils.isEmpty(index.getComment()) || !indexCommentSupported()) {
            return null;
        }
        return "comment on index " + quote(index.getName()) + " is '" + escapeLiteral(index.getComment()) + "'";
    }

    @Override
    public @Nullable String dropIndexSql(String table, String indexName) {
        if (!indexCapability().indexSupported()) {
            return null;
        }
        return dropIndexRequiresTable()
                ? "drop index " + quote(indexName) + " on " + quote(table)
                : "drop index " + quote(indexName);
    }

    @Override
    public @Nullable String dropColumnSql(String table, String column) {
        return dropColumnSupported()
                ? "alter table " + quote(table) + " drop column " + quote(column)
                : null;
    }

    @Override
    public boolean isLobColumn(DynamicColumn col) {
        if (StringUtils.isNotEmpty(col.getDbType())) {
            return false;
        }
        if (col.getKind() == DynamicColumnKind.STRING) {
            var len = col.getLength() == null ? 255 : col.getLength();
            if (!varcharLimit().exceeds(len)) {
                return false;
            }
        } else if (col.getKind() != DynamicColumnKind.LONG_TEXT) {
            return false;
        }
        //走到这里：LONG_TEXT，或 STRING 超长已降级为 longTextType()
        return lobLongText();
    }

    @Override
    public IndexCapability indexCapability() {
        return new IndexCapability(true, true, Integer.MAX_VALUE, false, 4,
                "ANSI 兜底方言，实际数据库未知，不做长度判定");
    }

    @Override
    public boolean cursorSnapshotStable() {
        return true;
    }

    @Override
    public String longTextType() {
        return "text";
    }

    @Override
    public VarcharLimit varcharLimit() {
        return new VarcharLimit(null, null, "类型本身无长度限制");
    }

    @Override
    public String existsSql() {
        return "select count(*) from information_schema.tables where table_schema = current_schema() and table_name = ?";
    }

    @Override
    public String listColumnsSql() {
        return "select column_name from information_schema.columns where table_schema = current_schema() and table_name = ?";
    }

    @Override
    public @Nullable String listColumnTypesSql() {
        return null;
    }

    @Override
    public String viewExistsSql() {
        return "select count(*) from information_schema.views where table_schema = current_schema() and table_name = ?";
    }

    @Override
    public String tableExistsSql() {
        return "select count(*) from information_schema.tables where table_schema = current_schema() "
                + "and table_name = ? and table_type = 'BASE TABLE'";
    }

    @Override
    public @Nullable String listIndexesSql() {
        return null;
    }

    @Override
    public @Nullable String tableCommentsSql() {
        return null;
    }

    // ---- 类型差异钩子 ----

    protected String idType() {
        return "bigint";
    }

    protected String intType() {
        return "int";
    }

    protected String decimalType(int precision, int scale) {
        return "decimal(" + precision + "," + scale + ")";
    }

    protected String stringType(int length) {
        return "varchar(" + length + ")";
    }

    protected String dateType() {
        return "date";
    }

    protected String timeType() {
        return "time";
    }

    /**
     * 日期时间类型
     *
     * @param declaredLength 列上声明的长度（小数秒精度），可为 null
     * @return 物理类型
     */
    protected String datetimeType(@Nullable Integer declaredLength) {
        return "timestamp";
    }

    protected String booleanType() {
        return "boolean";
    }

    // ---- DDL 能力钩子 ----

    /**
     * 建表列定义内联注释
     */
    protected boolean tableInlineColumnComment() {
        return false;
    }

    /**
     * 建表内联表注释子句（默认 MySQL 之外的 {@code comment '...'}）
     */
    protected String inlineTableCommentClause(String escapedComment) {
        return " comment '" + escapedComment + "'";
    }

    /**
     * 补列内联注释
     */
    protected boolean addColumnInlineComment() {
        return false;
    }

    /**
     * 独立 COMMENT ON（表/列注释）
     */
    @Override
    public boolean commentOnSupported() {
        return false;
    }

    /**
     * 列定义内联主键
     */
    protected boolean inlinePk() {
        return true;
    }

    /**
     * 列定义/补列支持 DEFAULT
     */
    protected boolean columnDefaultSupported() {
        return true;
    }

    /**
     * 列定义/补列支持 NOT NULL
     */
    protected boolean columnNotNullSupported() {
        return true;
    }

    /**
     * 建表要求首列为时间戳（TDengine）
     */
    protected boolean requiresLeadingTimestamp() {
        return false;
    }

    /**
     * 建表追加 MergeTree 引擎子句（ClickHouse）
     */
    protected boolean mergeTreeEngine() {
        return false;
    }

    /**
     * 补列括号风格（Oracle/达梦）
     */
    protected boolean addColumnParenthesized() {
        return false;
    }

    /**
     * 补列省略 COLUMN 关键字（SQL Server）
     */
    protected boolean addColumnWithoutColumnKeyword() {
        return false;
    }

    /**
     * 支持表注释更新
     */
    protected boolean alterTableCommentSupported() {
        return false;
    }

    /**
     * 支持数据库视图
     */
    protected boolean viewSupported() {
        return true;
    }

    /**
     * 支持在线删列
     */
    protected boolean dropColumnSupported() {
        return true;
    }

    /**
     * 支持在线补建主键
     */
    protected boolean addPrimaryKeySupported() {
        return true;
    }

    /**
     * 支持表改名
     */
    protected boolean renameTableSupported() {
        return true;
    }

    /**
     * 支持独立索引注释
     */
    protected boolean indexCommentSupported() {
        return false;
    }

    /**
     * 建索引内联注释（MySQL）
     */
    protected boolean inlineIndexComment() {
        return false;
    }

    /**
     * 删索引需带表名（MySQL/SQL Server）
     */
    @Override
    public boolean dropIndexRequiresTable() {
        return false;
    }

    /**
     * 长文本物理类型为大对象
     */
    protected boolean lobLongText() {
        return false;
    }

    /**
     * 日期时间常量使用 ANSI 字面量（Oracle/达梦）
     */
    protected boolean ansiDateTimeLiteral() {
        return false;
    }

    /**
     * 裸 NULL 需 CAST（Oracle/达梦/DB2/ClickHouse）
     */
    protected boolean castNullLiteral() {
        return false;
    }

    /**
     * 布尔常量使用 1/0 数值字面量
     */
    protected boolean numericBooleanLiteral() {
        return false;
    }

    // ---- 通用小工具 ----

    private String numericLiteral(Object value, String pattern, String label) {
        var text = String.valueOf(value).trim();
        AssertUtils.isTrue(text.matches(pattern), label + "[" + text + "]格式非法");
        return text;
    }

    private String booleanLiteral(Object value) {
        if (value instanceof Boolean b) {
            return b ? booleanTrueLiteral() : booleanFalseLiteral();
        }
        var text = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
        return switch (text) {
            case "true", "1" -> booleanTrueLiteral();
            case "false", "0" -> booleanFalseLiteral();
            default -> throw new ArgumentException("布尔常量[" + value + "]不可识别");
        };
    }

    // ---- 执行/扫描/分页/绑定能力（默认取 ANSI/通用口径） ----

    @Override
    public int inListLimit() {
        return 0;
    }

    @Override
    public SqlTemplateRenderer.ScanSyntax scanSyntax() {
        return SqlTemplateRenderer.ScanSyntax.COMMON;
    }

    @Override
    public boolean dateAsText() {
        return false;
    }

    @Override
    public boolean datetimeAsText() {
        return false;
    }

    @Override
    public boolean timeAsText() {
        return false;
    }

    @Override
    public String pagedSql(String coreSql, String projection) {
        return switch (pagingStyle()) {
            //rownum 分页要求排序在内层，且上限判定与行号过滤分属两层（同层 where 与 rownum 别名不能共存）
            //别名一律与产品无关（t/t_rn/t_outer）：内部别名不应携带可变更的业务命名
            case ROWNUM -> "select " + projection
                    + " from (select t.*, rownum t_rn from (" + coreSql
                    + ") t where rownum <= ?) t_outer where t_rn > ?";
            case OFFSET_FETCH -> coreSql + " offset ? rows fetch next ? rows only";
            case LIMIT_OFFSET -> coreSql + " limit ? offset ?";
        };
    }

    @Override
    public void appendPagingParams(List<Object> params, long offset, int limit) {
        switch (pagingStyle()) {
            //Oracle/达梦：先绑 rownum 上限（offset+limit），再绑行号下界
            case ROWNUM -> {
                params.add(offset + limit);
                params.add(offset);
            }
            case OFFSET_FETCH -> {
                params.add(offset);
                params.add((long) limit);
            }
            case LIMIT_OFFSET -> {
                params.add((long) limit);
                params.add(offset);
            }
        }
    }

    @Override
    public @Nullable String readOnlyTransactionSql() {
        return null;
    }

    @Override
    public boolean topRowLimitSupported() {
        return false;
    }

    @Override
    public String rowLimitSuffix(int limit) {
        return " limit " + limit;
    }

    @Override
    public int streamFetchSize(int configured) {
        return configured;
    }

    @Override
    public String qualifiedName(@Nullable String catalog, @Nullable String schema, String table) {
        var parts = new ArrayList<String>();
        if (StringUtils.isNotEmpty(schema)) {
            parts.add(quote(schema.trim()));
        }
        parts.add(quote(table.trim()));
        return String.join(".", parts);
    }

    @Override
    public boolean viewCommentIsPlaceholder() {
        return false;
    }

    @Override
    public boolean modifyColumnRequiresDefaultDrop() {
        return false;
    }

    @Override
    public PhysicalTypeMapper.@Nullable Mapping physicalType(String baseType, @Nullable Integer size,
                                                             @Nullable Integer scale) {
        return null;
    }

    @Override
    public PagingStyle pagingStyle() {
        return PagingStyle.LIMIT_OFFSET;
    }

    @Override
    public @Nullable String defaultSchema() {
        return null;
    }

    @Override
    public boolean catalogAsNamespace() {
        return false;
    }

    @Override
    public boolean inlineTableComment() {
        return false;
    }

    @Override
    public boolean inlineColumnComment() {
        return false;
    }

    @Override
    public @Nullable String identityClause() {
        return null;
    }

    @Override
    public boolean autoIncrementSuffix() {
        return false;
    }

    @Override
    public boolean foreignKeyDropByKeyword() {
        return false;
    }

    @Override
    public boolean rowIdPseudoColumn() {
        return false;
    }

    @Override
    public boolean rowIdPaging() {
        return false;
    }

    @Override
    public boolean identityInsertRequired() {
        return false;
    }

    @Override
    public boolean rowStreamingPreferred() {
        return false;
    }

    @Override
    public boolean exactDecimalSupported() {
        return true;
    }

    @Override
    public boolean upsertSupported() {
        return true;
    }

    @Override
    public boolean columnTypeTextFromCatalog() {
        return false;
    }

    /**
     * 字符上限的便捷构造
     *
     * @param maxLength 上限
     * @param note      口径说明
     * @return 上限描述
     */
    protected static VarcharLimit charLimit(int maxLength, String note) {
        return new VarcharLimit(maxLength, LengthUnit.CHAR, note);
    }

    /**
     * 字节上限的便捷构造
     *
     * @param maxLength 上限
     * @param note      口径说明
     * @return 上限描述
     */
    protected static VarcharLimit byteLimit(int maxLength, String note) {
        return new VarcharLimit(maxLength, LengthUnit.BYTE, note);
    }
}
