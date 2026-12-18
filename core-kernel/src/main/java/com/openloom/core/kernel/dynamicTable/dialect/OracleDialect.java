package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.IndexCapability;
import com.openloom.core.kernel.dynamicTable.VarcharLimit;

import java.util.Set;

/**
 * Oracle 方言：定长文本用 nvarchar2，TIME 无原生类型映射为 varchar(8)，长文本 clob
 */
public final class OracleDialect extends OracleFamilyDialect {

    @Override
    public Set<DynamicDatabase> supportedDbTypes() {
        return Set.of(DynamicDatabase.ORACLE);
    }

    @Override
    protected String stringType(int length) {
        return "nvarchar2(" + length + ")";
    }

    @Override
    protected String timeType() {
        return "varchar(8)";
    }

    @Override
    public String longTextType() {
        return "clob";
    }

    @Override
    public VarcharLimit varcharLimit() {
        return charLimit(4000, "标准 MAX_STRING_SIZE 下的字符上限");
    }

    @Override
    public IndexCapability indexCapability() {
        return new IndexCapability(true, true, 6398, false, 2,
                "上限取自 8K 数据块的文档值 6398 字节，随块大小与 MAX_STRING_SIZE 变化；nvarchar2 每字符按 2 字节估算");
    }

    @Override
    public boolean rowIdPaging() {
        return true;
    }
}
