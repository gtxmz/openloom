package com.openloom.dataflow.engine.node;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 属性字段结构测试：行内子字段（record-list）在链式改写中不得丢失，空子字段归一为 null。
 *
 * @since 0.0.1
 */
class PropertyFieldTest {

    @Test
    void emptyItemFieldsNormalizedToNull() {
        PropertyField field = new PropertyField("orders", "排序项", "record-list", true, List.of(), null,
                null, null, null, null, null, List.of(), List.of());
        assertNull(field.itemFields());
    }

    @Test
    void itemFieldsKeptThroughChainedWithers() {
        List<PropertyField> items = List.of(
                new PropertyField("column", "排序列", "string", true, List.of(), null, null, null),
                new PropertyField("desc", "降序", "boolean", false, List.of(), false, null, null));
        PropertyField field = new PropertyField("orders", "排序项", "record-list", true, List.of(), null,
                null, null)
                .withItemFields(items)
                .withNote("每行一个排序项")
                .withVisibleWhen("mode == 'SORT'")
                .withColumnSource("input:0")
                .withRule(FieldRule.itemsRequired("column", "存在未设置排序列的排序项"))
                .withRules(List.of(FieldRule.pattern(TableRefsLike.IDENTIFIER, "列名不合法")));
        assertNotNull(field.itemFields());
        assertEquals(2, field.itemFields().size());
        assertEquals(items, field.itemFields());
        assertEquals("每行一个排序项", field.note());
        assertEquals("mode == 'SORT'", field.visibleWhen());
        assertEquals("input:0", field.columnSource());
        assertEquals(2, field.rules().size());
    }

    @Test
    void recordListFactoryBuildsItemFieldContainer() {
        PropertyField field = PropertyField.recordList("metrics", "聚合指标", "每行一个指标",
                List.of(new PropertyField("name", "输出列名", "string", true, List.of(), null, null, null)));
        assertEquals("record-list", field.type());
        assertEquals("metrics", field.name());
        assertNotNull(field.itemFields());
        assertEquals(1, field.itemFields().size());
        assertTrue(field.itemFields().getFirst().required());
    }

    /**
     * 标识符正则（避免测试依赖节点 builtin 包内的常量可见性）
     */
    private static final class TableRefsLike {
        private static final String IDENTIFIER = "^[A-Za-z_][A-Za-z0-9_]*$";
    }
}
