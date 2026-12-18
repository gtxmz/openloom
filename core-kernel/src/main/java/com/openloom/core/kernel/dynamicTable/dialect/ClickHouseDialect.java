package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.IndexCapability;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;
import com.openloom.core.utils.SqlTemplateRenderer;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Set;

/**
 * ClickHouse 方言：驼峰类型名，DateTime64 支持小数秒精度，目录查询走 information_schema/system 表
 */
public final class ClickHouseDialect extends AbstractSqlDialect {

    @Override
    public Set<DynamicDatabase> supportedDbTypes() {
        return Set.of(DynamicDatabase.CLICKHOUSE);
    }

    @Override
    public String quote(String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    @Override
    protected String idType() {
        return "Int64";
    }

    @Override
    protected String intType() {
        return "Int32";
    }

    @Override
    protected String decimalType(int precision, int scale) {
        return "Decimal(" + precision + "," + scale + ")";
    }

    @Override
    protected String stringType(int length) {
        return "String";
    }

    @Override
    protected String dateType() {
        return "Date";
    }

    @Override
    protected String timeType() {
        return "String";
    }

    @Override
    protected String datetimeType(@Nullable Integer declaredLength) {
        int precision = declaredLength == null ? 0 : Math.max(0, declaredLength);
        return precision > 0 ? "DateTime64(" + Math.min(precision, 9) + ")" : "DateTime";
    }

    @Override
    protected String booleanType() {
        return "Bool";
    }

    @Override
    public String longTextType() {
        return "String";
    }

    @Override
    public String existsSql() {
        return "select count(*) from information_schema.tables where table_schema = currentDatabase() and table_name = ?";
    }

    @Override
    public String listColumnsSql() {
        return "select name from system.columns where database = currentDatabase() and table = ?";
    }

    @Override
    public String viewExistsSql() {
        return "select count(*) from information_schema.tables where table_schema = currentDatabase() "
                + "and table_name = ? and table_type = 'VIEW'";
    }

    @Override
    public String tableExistsSql() {
        return "select count(*) from information_schema.tables where table_schema = currentDatabase() "
                + "and table_name = ? and table_type = 'BASE TABLE'";
    }

    @Override
    public String tableCommentsSql() {
        return """
                select name as table_name, comment as table_comment
                from system.tables
                where database = currentDatabase()""";
    }

    @Override
    public String escapeLiteral(String text) {
        return text.replace("\\", "\\\\").replace("'", "''");
    }

    @Override
    protected boolean inlinePk() {
        return false;
    }

    @Override
    protected boolean columnNotNullSupported() {
        return false;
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
    protected boolean mergeTreeEngine() {
        return true;
    }

    @Override
    protected boolean alterTableCommentSupported() {
        return true;
    }

    @Override
    protected boolean castNullLiteral() {
        return true;
    }

    @Override
    protected boolean addPrimaryKeySupported() {
        return false;
    }

    @Override
    public String alterTableCommentSql(String table, String comment) {
        if (comment == null || comment.isEmpty()) {
            return null;
        }
        return "alter table " + quote(table) + " modify comment '" + escapeLiteral(comment) + "'";
    }

    @Override
    public String renameTableSql(String table, String newTable) {
        if (newTable == null || newTable.isEmpty() || newTable.equals(table)) {
            return null;
        }
        return "rename table " + quote(table) + " to " + quote(newTable);
    }

    @Override
    public String modifyColumnSql(String table, DynamicColumn col) {
        return "alter table " + quote(table) + " modify column " + quote(col.getName()) + " " + columnType(col);
    }

    @Override
    public String setNotNullSql(String table, DynamicColumn col) {
        return null;
    }

    @Override
    public IndexCapability indexCapability() {
        return new IndexCapability(false, false, 0, false, 4,
                "仅支持 ORDER BY 排序键与跳数索引，无通用 create index 语法");
    }

    @Override
    public SqlTemplateRenderer.ScanSyntax scanSyntax() {
        return new SqlTemplateRenderer.ScanSyntax(false, false, true, true);
    }

    @Override
    public boolean timeAsText() {
        return true;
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
    public PhysicalTypeMapper.Mapping physicalType(String baseType, @Nullable Integer size,
                                                   @Nullable Integer scale) {
        return PhysicalTypeMapper.clickHouseType(baseType);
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
    public boolean upsertSupported() {
        return false;
    }
}
