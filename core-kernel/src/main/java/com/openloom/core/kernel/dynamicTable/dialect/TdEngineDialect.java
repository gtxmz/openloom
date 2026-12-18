package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.IndexCapability;
import com.openloom.core.kernel.dynamicTable.VarcharLimit;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Set;

/**
 * TDengine 方言：计时库无原生 DATE/TIME/BOOLEAN/DECIMAL，分别映射为 timestamp、varchar(8)、bool、double；
 * 目录查询走 information_schema 的 ins_* 表
 */
public final class TdEngineDialect extends AbstractSqlDialect {

    @Override
    public Set<DynamicDatabase> supportedDbTypes() {
        return Set.of(DynamicDatabase.TDENGINE);
    }

    @Override
    public String quote(String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    @Override
    protected String decimalType(int precision, int scale) {
        return "double";
    }

    @Override
    protected String dateType() {
        return "timestamp";
    }

    @Override
    protected String timeType() {
        return "varchar(8)";
    }

    @Override
    protected String datetimeType(@Nullable Integer declaredLength) {
        return "timestamp";
    }

    @Override
    protected String booleanType() {
        return "bool";
    }

    @Override
    public String longTextType() {
        return "varchar(65534)";
    }

    @Override
    public VarcharLimit varcharLimit() {
        return byteLimit(65534, "varchar 字节上限");
    }

    @Override
    public String existsSql() {
        return "select count(*) from information_schema.ins_tables where table_name = ?";
    }

    @Override
    public String listColumnsSql() {
        return "select column_name from information_schema.ins_columns where table_name = ?";
    }

    @Override
    public String viewExistsSql() {
        return "select count(*) from information_schema.ins_tables where table_name = ?";
    }

    @Override
    public String tableExistsSql() {
        return "select count(*) from information_schema.ins_tables where table_name = ?";
    }

    @Override
    public String tableCommentsSql() {
        return """
                select table_name, table_comment
                from information_schema.ins_tables""";
    }

    @Override
    protected boolean inlinePk() {
        return false;
    }

    @Override
    protected boolean columnDefaultSupported() {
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
    protected boolean requiresLeadingTimestamp() {
        return true;
    }

    @Override
    protected boolean viewSupported() {
        return false;
    }

    @Override
    protected boolean dropColumnSupported() {
        return false;
    }

    @Override
    protected boolean addPrimaryKeySupported() {
        return false;
    }

    @Override
    protected boolean renameTableSupported() {
        return false;
    }

    @Override
    public String setNotNullSql(String table, DynamicColumn col) {
        return null;
    }

    @Override
    public IndexCapability indexCapability() {
        return new IndexCapability(false, false, 0, false, 1,
                "仅支持标签列索引，无通用 create index 语法");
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

    @Override
    public boolean exactDecimalSupported() {
        return false;
    }
}
