package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.IndexCapability;
import com.openloom.core.kernel.dynamicTable.VarcharLimit;

import java.util.Set;

/**
 * 达梦方言：数据字典与数值族同 Oracle，字符类型按字节计量，长文本 text
 */
public final class DamengDialect extends OracleFamilyDialect {

    @Override
    public Set<DynamicDatabase> supportedDbTypes() {
        return Set.of(DynamicDatabase.DAMENG);
    }

    @Override
    public String longTextType() {
        return "text";
    }

    @Override
    public VarcharLimit varcharLimit() {
        return byteLimit(8188, "默认 8K 页 VARCHAR 字节上限");
    }

    @Override
    public IndexCapability indexCapability() {
        return new IndexCapability(true, true, 4096, false, 1,
                "上限取自默认 8K 页的 4096 字节，随页大小变化；VARCHAR(n) 的 n 是字节还是字符取决于实例 LENGTH_IN_CHAR 参数，此处按字节估算");
    }

    @Override
    public String identityClause() {
        return " IDENTITY(1,1)";
    }
}
