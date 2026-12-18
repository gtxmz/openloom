package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 物化预算测试：预算内正常收集、超行数/超字节抛明确异常（文案含上限数值与可操作建议）、按配置装配回退默认。
 */
class MaterializerTest {

    @Test
    void collectsWithinBudget() {
        var dataSet = DataSet.of(DataSet.columnsOf("id"),
                List.of(new Row(new Object[]{1}), new Row(new Object[]{2})));
        var rows = Materializer.collect(dataSet, new MaterializeBudget(10, 1024 * 1024), "用户表");
        assertEquals(2, rows.size());
    }

    @Test
    void rejectsRowsOverLimitWithActionableMessage() {
        var dataSet = DataSet.of(DataSet.columnsOf("id"),
                List.of(new Row(new Object[]{1}), new Row(new Object[]{2}), new Row(new Object[]{3})));
        var error = assertThrows(BusinessException.class,
                () -> Materializer.collect(dataSet, new MaterializeBudget(2, 1024 * 1024), "用户表"));
        assertTrue(error.getMessage().contains("整份数据读入内存"));
        assertTrue(error.getMessage().contains("2 行"));
        assertTrue(error.getMessage().contains("流式节点"));
    }

    @Test
    void rejectsBytesOverLimitWithActionableMessage() {
        var row = new Row(new Object[]{"x".repeat(100)});
        var dataSet = DataSet.of(DataSet.columnsOf("name"), List.of(row));
        var error = assertThrows(BusinessException.class,
                () -> Materializer.collect(dataSet, new MaterializeBudget(100, 100), "用户表"));
        assertTrue(error.getMessage().contains("整份数据读入内存"));
        assertTrue(error.getMessage().contains("字节"));
        assertTrue(error.getMessage().contains("流式节点"));
    }

    @Test
    void budgetOfFallsBackToDefaultPerInvalidField() {
        assertEquals(MaterializeBudget.DEFAULT, MaterializeBudget.of(null, null));
        assertEquals(new MaterializeBudget(MaterializeBudget.DEFAULT.maxRows(), 2048L),
                MaterializeBudget.of(0L, 2048L));
        assertEquals(new MaterializeBudget(10L, MaterializeBudget.DEFAULT.maxBytes()),
                MaterializeBudget.of(10L, -1L));
        assertEquals(new MaterializeBudget(10L, 2048L), MaterializeBudget.of(10L, 2048L));
    }

    @Test
    void budgetOfMbConvertsDecimalMegabytesToBytes() {
        assertEquals(new MaterializeBudget(10L, 32L * 1024 * 1024), MaterializeBudget.ofMb(10L, 32D));
        assertEquals(new MaterializeBudget(10L, 34_078_720L), MaterializeBudget.ofMb(10L, 32.5D));
        assertEquals(MaterializeBudget.DEFAULT, MaterializeBudget.ofMb(null, 0D));
    }
}
