package com.openloom.core.utils;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.configuration.nameconversion.NameConversion;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import com.openloom.core.service.impl.schema.DynamicTableFacade;

/**
 * 实体列默认值解析测试：注解优先、回落 easy-query {@code @Column.dbDefault}、均未声明时不下发。
 *
 * <p>解析入口 {@code entityColumns} 为私有方法，这里用反射调用，避免为测试放宽生产可见性。</p>
 */
class TableColumnDefaultValueParsingTest {

    @Test
    void defaultValueResolvesFromAnnotationThenColumnDbDefault() throws Exception {
        var columns = parse(DemoEntity.class);
        assertEquals("'x'", column(columns, "a").getDefaultValue(), "@TableColumn.defaultValue 应直接生效");
        assertEquals("0", column(columns, "b").getDefaultValue(), "@TableColumn 未声明时应回落 @Column.dbDefault");
        assertNull(column(columns, "c").getDefaultValue(), "均未声明时不应下发默认值");
    }

    @SuppressWarnings("unchecked")
    private static List<DynamicColumn> parse(Class<?> entityType) throws Exception {
        var method = DynamicTableFacade.class.getDeclaredMethod("entityColumns", NameConversion.class, Class.class);
        method.setAccessible(true);
        return (List<DynamicColumn>) method.invoke(null, null, entityType);
    }

    private static DynamicColumn column(List<DynamicColumn> columns, String name) {
        return columns.stream().filter(c -> c.getName().equals(name)).findFirst().orElseThrow();
    }

    static class DemoEntity {
        @TableColumn(kind = DynamicColumnKind.STRING, length = 32, defaultValue = "'x'")
        private String a;

        @Column(dbType = "int", dbDefault = "0")
        @TableColumn(kind = DynamicColumnKind.INT)
        private Integer b;

        @TableColumn(kind = DynamicColumnKind.INT)
        private Integer c;
    }
}
