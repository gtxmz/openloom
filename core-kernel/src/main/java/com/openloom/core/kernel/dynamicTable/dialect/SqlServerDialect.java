package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.IndexCapability;
import com.openloom.core.kernel.dynamicTable.VarcharLimit;
import com.openloom.core.utils.SqlTemplateRenderer;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Set;

/**
 * SQL Server 方言：定长文本 nvarchar，日期时间 datetime2，布尔 bit，表注释走 MS_Description 扩展属性
 */
public final class SqlServerDialect extends AbstractSqlDialect {

    @Override
    public Set<DynamicDatabase> supportedDbTypes() {
        return Set.of(DynamicDatabase.SQLSERVER);
    }

    @Override
    public String quote(String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    @Override
    protected String stringType(int length) {
        return "nvarchar(" + length + ")";
    }

    @Override
    protected String datetimeType(@Nullable Integer declaredLength) {
        return "datetime2";
    }

    @Override
    protected String booleanType() {
        return "bit";
    }

    @Override
    public String longTextType() {
        return "nvarchar(max)";
    }

    @Override
    public VarcharLimit varcharLimit() {
        return charLimit(4000, "标准 MAX_STRING_SIZE 下的字符上限");
    }

    @Override
    public String existsSql() {
        return "select count(*) from information_schema.tables where table_schema = schema_name() and table_name = ?";
    }

    @Override
    public String listColumnsSql() {
        return "select column_name from information_schema.columns where table_schema = schema_name() and table_name = ?";
    }

    @Override
    public String listColumnTypesSql() {
        return """
                select column_name, data_type as type_name,
                       coalesce(nullif(character_maximum_length, -1), numeric_precision) as size, numeric_scale as scale,
                       is_nullable as nullable
                from information_schema.columns
                where table_schema = schema_name() and table_name = ?""";
    }

    @Override
    public String viewExistsSql() {
        return "select count(*) from information_schema.views where table_schema = schema_name() and table_name = ?";
    }

    @Override
    public String tableExistsSql() {
        return "select count(*) from information_schema.tables where table_schema = schema_name() "
                + "and table_name = ? and table_type = 'BASE TABLE'";
    }

    @Override
    public String listIndexesSql() {
        return """
                select i.name as index_name, case when i.is_unique then 0 else 1 end as non_unique,
                       c.name as column_name, ic.key_ordinal as seq
                from sys.indexes i
                join sys.index_columns ic on ic.object_id = i.object_id and ic.index_id = i.index_id
                join sys.columns c on c.object_id = ic.object_id and c.column_id = ic.column_id
                join sys.tables t on t.object_id = i.object_id
                where t.name = ? and i.name is not null and i.is_primary_key = 0
                order by i.name, ic.key_ordinal""";
    }

    @Override
    public String tableCommentsSql() {
        return """
                select o.name as table_name, cast(ep.value as nvarchar(4000)) as table_comment
                from sys.objects o
                join sys.schemas s on s.schema_id = o.schema_id
                left join sys.extended_properties ep on ep.class = 1 and ep.major_id = o.object_id
                    and ep.minor_id = 0 and ep.name = 'MS_Description'
                where o.type in ('U', 'V') and s.name = schema_name()""";
    }

    @Override
    protected boolean addColumnWithoutColumnKeyword() {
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
    public String modifyColumnSql(String table, DynamicColumn col) {
        return "alter table " + quote(table) + " alter column " + quote(col.getName()) + " "
                + columnType(col) + (col.isNotNull() ? " not null" : " null");
    }

    @Override
    public String renameTableSql(String table, String newTable) {
        if (newTable == null || newTable.isEmpty() || newTable.equals(table)) {
            return null;
        }
        return "exec sp_rename '" + escapeLiteral(table) + "', '" + escapeLiteral(newTable) + "'";
    }

    @Override
    public String setNotNullSql(String table, DynamicColumn col) {
        return "alter table " + quote(table) + " alter column " + quote(col.getName())
                + " " + columnType(col) + " not null";
    }

    @Override
    public IndexCapability indexCapability() {
        return new IndexCapability(true, true, 1700, false, 2,
                "非聚集索引键上限 1700 字节，随版本与索引类型变化；nvarchar 每字符按 2 字节估算");
    }

    @Override
    public SqlTemplateRenderer.ScanSyntax scanSyntax() {
        return new SqlTemplateRenderer.ScanSyntax(true, false, false, false);
    }

    @Override
    public PagingStyle pagingStyle() {
        return PagingStyle.OFFSET_FETCH;
    }

    @Override
    public String defaultSchema() {
        return "dbo";
    }

    @Override
    public String identityClause() {
        return " IDENTITY(1,1)";
    }

    @Override
    public boolean identityInsertRequired() {
        return true;
    }

    @Override
    public boolean topRowLimitSupported() {
        return true;
    }

    @Override
    public String qualifiedName(@Nullable String catalog, @Nullable String schema, String table) {
        var parts = new ArrayList<String>();
        if (catalog != null && !catalog.isEmpty()) {
            parts.add(quote(catalog.trim()));
        }
        if (schema != null && !schema.isEmpty()) {
            parts.add(quote(schema.trim()));
        }
        parts.add(quote(table.trim()));
        return String.join(".", parts);
    }

    @Override
    public boolean modifyColumnRequiresDefaultDrop() {
        return true;
    }
}
