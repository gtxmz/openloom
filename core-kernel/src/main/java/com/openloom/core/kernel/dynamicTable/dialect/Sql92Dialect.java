package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;

import java.util.Set;

/**
 * ANSI 兜底方言：easy-query 识别不出具体库（database=sql92）时的保守实现，全部取标准语法
 */
public final class Sql92Dialect extends AbstractSqlDialect {

    @Override
    public Set<DynamicDatabase> supportedDbTypes() {
        return Set.of(DynamicDatabase.SQL92);
    }

    @Override
    protected boolean dropColumnSupported() {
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
    public PagingStyle pagingStyle() {
        return PagingStyle.OFFSET_FETCH;
    }

    @Override
    public boolean catalogAsNamespace() {
        return true;
    }
}
