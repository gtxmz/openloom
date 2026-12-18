package com.openloom.core.service.impl.schema;

import com.openloom.core.service.impl.schema.DynamicTableFacade.PhysicalColumn;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 物理列类型展示文本测试
 */
class PhysicalDetailTest {

    /**
     * 类型名已含长度段时原样展示，不再追加精度
     */
    @Test
    void keepsTypeTextThatAlreadyCarriesArguments() {
        assertEquals("int(11)", DynamicTableFacade.physicalDetail(new PhysicalColumn("c", "int(11)", 10, 0, null)));
        assertEquals("varchar(255)", DynamicTableFacade.physicalDetail(new PhysicalColumn("c", "varchar(255)", 255, 0, null)));
        assertEquals("int(11) unsigned", DynamicTableFacade.physicalDetail(
                new PhysicalColumn("c", "int(11) unsigned", 10, 0, null)));
    }

    /**
     * 类型名不带长度段时补精度与小数位
     */
    @Test
    void appendsArgumentsWhenTypeNameHasNone() {
        assertEquals("varchar(255)", DynamicTableFacade.physicalDetail(new PhysicalColumn("c", "varchar", 255, null, null)));
        assertEquals("decimal(18,2)", DynamicTableFacade.physicalDetail(new PhysicalColumn("c", "decimal", 18, 2, null)));
        assertEquals("int", DynamicTableFacade.physicalDetail(new PhysicalColumn("c", "int", null, null, null)));
    }
}
