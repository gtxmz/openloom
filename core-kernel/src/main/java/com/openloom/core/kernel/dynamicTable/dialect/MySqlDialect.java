package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.IndexCapability;
import com.openloom.core.kernel.dynamicTable.VarcharLimit;
import com.openloom.core.utils.SqlTemplateRenderer;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * MySQL 方言
 */
public final class MySqlDialect extends AbstractSqlDialect {

    @Override
    public Set<DynamicDatabase> supportedDbTypes() {
        return Set.of(DynamicDatabase.MYSQL);
    }

    @Override
    public String quote(String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    @Override
    protected String datetimeType(@Nullable Integer declaredLength) {
        int precision = declaredLength == null ? 0 : Math.max(0, declaredLength);
        return precision > 0 ? "datetime(" + Math.min(precision, 6) + ")" : "datetime";
    }

    @Override
    protected String booleanType() {
        return "tinyint(1)";
    }

    @Override
    public String longTextType() {
        return "longtext";
    }

    @Override
    public VarcharLimit varcharLimit() {
        return charLimit(16383, "utf8mb4 下 65535 字节行内单列字符上限");
    }

    @Override
    public String existsSql() {
        return "select count(*) from information_schema.tables where table_schema = database() and table_name = ?";
    }

    @Override
    public String listColumnsSql() {
        return "select column_name from information_schema.columns where table_schema = database() and table_name = ?";
    }

    @Override
    public String listColumnTypesSql() {
        return """
                select column_name, column_type as type_name,
                       coalesce(character_maximum_length, numeric_precision) as size, numeric_scale as scale,
                       is_nullable as nullable
                from information_schema.columns
                where table_schema = database() and table_name = ?""";
    }

    @Override
    public String viewExistsSql() {
        return "select count(*) from information_schema.tables where table_schema = database() "
                + "and table_name = ? and table_type = 'VIEW'";
    }

    @Override
    public String tableExistsSql() {
        return "select count(*) from information_schema.tables where table_schema = database() "
                + "and table_name = ? and table_type = 'BASE TABLE'";
    }

    @Override
    public String listIndexesSql() {
        return """
                select index_name, non_unique, column_name, seq_in_index as seq
                from information_schema.statistics
                where table_schema = database() and table_name = ? and index_name <> 'PRIMARY'
                order by index_name, seq_in_index""";
    }

    @Override
    public String tableCommentsSql() {
        return """
                select table_name, table_comment
                from information_schema.tables
                where table_schema = database()""";
    }

    @Override
    public String escapeLiteral(String text) {
        return text.replace("\\", "\\\\").replace("'", "''");
    }

    @Override
    protected String inlineTableCommentClause(String escapedComment) {
        return " comment='" + escapedComment + "'";
    }

    @Override
    protected boolean tableInlineColumnComment() {
        return true;
    }

    @Override
    protected boolean addColumnInlineComment() {
        return true;
    }

    @Override
    protected boolean alterTableCommentSupported() {
        return true;
    }

    @Override
    protected boolean inlineIndexComment() {
        return true;
    }

    @Override
    public boolean dropIndexRequiresTable() {
        return true;
    }

    @Override
    protected boolean lobLongText() {
        return true;
    }

    @Override
    protected boolean numericBooleanLiteral() {
        return true;
    }

    @Override
    public String alterTableCommentSql(String table, String comment) {
        if (comment == null || comment.isEmpty()) {
            return null;
        }
        return "alter table " + quote(table) + " comment = '" + escapeLiteral(comment) + "'";
    }

    @Override
    public String modifyColumnSql(String table, DynamicColumn col) {
        var definition = new StringBuilder(columnType(col));
        if (col.isNotNull()) {
            definition.append(" not null");
        }
        if (StringUtils.isNotEmpty(col.getDefaultValue())) {
            definition.append(" default ").append(col.getDefaultValue());
        }
        if (StringUtils.isNotEmpty(col.getComment())) {
            definition.append(" comment '").append(escapeLiteral(col.getComment())).append("'");
        }
        return "alter table " + quote(table) + " modify column " + quote(col.getName()) + " " + definition;
    }

    @Override
    public String setNotNullSql(String table, DynamicColumn col) {
        return modifyColumnSql(table, col);
    }

    @Override
    public String addPrimaryKeySql(String table, List<String> columns) {
        if (columns == null || columns.isEmpty()) {
            return null;
        }
        var cols = String.join(", ", columns.stream().map(this::quote).toList());
        return "alter table " + quote(table) + " add primary key (" + cols + ")";
    }

    @Override
    public IndexCapability indexCapability() {
        return new IndexCapability(true, true, 3072, true, 4,
                "InnoDB DYNAMIC 行格式下单个索引键上限 3072 字节，建索引时强制校验；utf8mb4 每字符按 4 字节估算，列字符集为 gbk/latin1 时估算偏严");
    }

    @Override
    public SqlTemplateRenderer.ScanSyntax scanSyntax() {
        return new SqlTemplateRenderer.ScanSyntax(false, false, true, true);
    }

    @Override
    public String readOnlyTransactionSql() {
        return "SET TRANSACTION READ ONLY";
    }

    @Override
    public int streamFetchSize(int configured) {
        // Connector/J 以负值表示逐行流式
        return Integer.MIN_VALUE;
    }

    @Override
    public String qualifiedName(@Nullable String catalog, @Nullable String schema, String table) {
        var parts = new ArrayList<String>();
        var namespace = StringUtils.isNotEmpty(schema) ? schema : catalog;
        if (StringUtils.isNotEmpty(namespace)) {
            parts.add(quote(namespace.trim()));
        }
        parts.add(quote(table.trim()));
        return String.join(".", parts);
    }

    @Override
    public boolean viewCommentIsPlaceholder() {
        return true;
    }

    @Override
    public boolean catalogAsNamespace() {
        return true;
    }

    @Override
    public boolean inlineTableComment() {
        return true;
    }

    @Override
    public boolean inlineColumnComment() {
        return true;
    }

    @Override
    public boolean autoIncrementSuffix() {
        return true;
    }

    @Override
    public boolean foreignKeyDropByKeyword() {
        return true;
    }

    @Override
    public boolean rowStreamingPreferred() {
        return true;
    }

    @Override
    public boolean columnTypeTextFromCatalog() {
        return true;
    }
}
