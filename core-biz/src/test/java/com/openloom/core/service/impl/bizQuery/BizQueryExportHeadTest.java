package com.openloom.core.service.impl.bizQuery;

import com.openloom.core.excel.read.ExcelReader;
import com.openloom.core.excel.write.ExcelWorkbook;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 导出表头契约：表头按列横排在第一行，每个字段恰好占一列。
 * <p>把全部列名整体包成一层（外层只有 1 个元素）会被解释成「1 列、多级表头」，导出结果整表竖排，
 * 故此处同时断言结构方向与真实写盘后的表头位置。</p>
 * <p>纯逻辑用例，不启动 Solon 容器、不连库。</p>
 */
class BizQueryExportHeadTest {

    @Test
    void eachFieldTakesOneColumn() {
        var headList = BizQueryService.buildExportHeadList(List.of("编码", "名称", "数量"));
        assertEquals(3, headList.size());
        headList.forEach(column -> assertEquals(1, column.size()));
        assertEquals(List.of("编码"), headList.get(0));
    }

    @Test
    void headerSitsOnFirstRowAcrossAllColumns() throws Exception {
        var headers = List.of("编码", "名称", "数量");
        var file = new File(System.getProperty("java.io.tmpdir"),
                "openloom-export-head-" + System.nanoTime() + ".xlsx");
        try {
            try (var workbook = new ExcelWorkbook(null)) {
                var line = new ArrayList<Object>();
                line.add("A001");
                line.add("华东仓");
                line.add(12);
                var lines = new ArrayList<List<Object>>();
                lines.add(line);
                workbook.createSheet("数据", headers).write(lines);
                workbook.writeTo(file);
            }
            List<List<String>> rows;
            try (var input = new FileInputStream(file)) {
                rows = ExcelReader.readRawRows(input);
            }
            //不跳表头读回：第一行是表头，第二行是数据，且两行都是 3 列（不是竖排的单列）
            assertEquals(2, rows.size());
            assertEquals(headers, rows.get(0));
            assertEquals(3, rows.get(1).size());
            assertEquals("A001", rows.get(1).get(0));
            assertEquals("华东仓", rows.get(1).get(1));
        } finally {
            file.delete();
        }
    }
}
