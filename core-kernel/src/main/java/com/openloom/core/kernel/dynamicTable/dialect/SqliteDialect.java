package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.IndexCapability;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * SQLite 方言：动态类型，整数 integer、数值 numeric、文本 text；无表注释机制
 */
public final class SqliteDialect extends AbstractSqlDialect {

    @Override
    public Set<DynamicDatabase> supportedDbTypes() {
        return Set.of(DynamicDatabase.SQLITE);
    }

    @Override
    protected String idType() {
        return "integer";
    }

    @Override
    protected String intType() {
        return "integer";
    }

    @Override
    protected String decimalType(int precision, int scale) {
        return "numeric";
    }

    @Override
    protected String stringType(int length) {
        return "text";
    }

    @Override
    protected String dateType() {
        return "text";
    }

    @Override
    protected String timeType() {
        return "text";
    }

    @Override
    protected String datetimeType(@Nullable Integer declaredLength) {
        return "text";
    }

    @Override
    protected String booleanType() {
        return "integer";
    }

    @Override
    public String existsSql() {
        return "select count(*) from sqlite_master where type = 'table' and name = ?";
    }

    @Override
    public String listColumnsSql() {
        return "select name from pragma_table_info(?)";
    }

    @Override
    public String listColumnTypesSql() {
        return """
                select name as column_name, type as type_name, null as size, null as scale,
                       case when "notnull" = 0 then 'YES' else 'NO' end as nullable
                from pragma_table_info(?)""";
    }

    @Override
    public String viewExistsSql() {
        return "select count(*) from sqlite_master where type = 'view' and name = ?";
    }

    @Override
    public String tableExistsSql() {
        return "select count(*) from sqlite_master where type = 'table' and name = ?";
    }

    @Override
    public String listIndexesSql() {
        return """
                select il.name as index_name, 1 - il."unique" as non_unique,
                       ii.name as column_name, ii.seqno + 1 as seq
                from pragma_index_list(?) il
                join pragma_index_info(il.name) ii
                where il.origin <> 'pk'
                order by il.name, ii.seqno""";
    }

    @Override
    protected boolean addPrimaryKeySupported() {
        return false;
    }

    @Override
    public String setNotNullSql(String table, DynamicColumn col) {
        return null;
    }

    @Override
    public IndexCapability indexCapability() {
        return new IndexCapability(true, true, Integer.MAX_VALUE, false, 4,
                "B-tree 单条记录上限约为页大小的十分之一且无固定文档值，不做长度判定");
    }

    @Override
    public boolean dateAsText() {
        return true;
    }

    @Override
    public boolean datetimeAsText() {
        return true;
    }

    @Override
    public boolean timeAsText() {
        return true;
    }
}
