package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 物化工具：把惰性数据集落入内存并严格执行物化预算（超限抛明确异常，不静默截断）。
 *
 * @since 0.0.1
 */
public final class Materializer {

    private Materializer() {
    }

    /**
     * 收集全部行（受物化预算约束）
     *
     * @param dataSet 数据集
     * @param budget  物化预算
     * @param nodeName 节点名称（异常定位用）
     * @return 行清单
     */
    public static List<Row> collect(DataSet dataSet, MaterializeBudget budget, String nodeName) {
        List<Row> rows = new ArrayList<>();
        long bytes = 0;
        Iterator<Row> iterator = BatchIterators.toRows(dataSet);
        while (iterator.hasNext()) {
            Row row = iterator.next();
            if (rows.size() >= budget.maxRows()) {
                throw new BusinessException("节点[" + nodeName + "]需把整份数据读入内存，已超过平台上限 "
                        + budget.maxRows() + " 行；请先在上游过滤或限行缩小数据范围，或改用过滤、映射、去重等流式节点");
            }
            bytes += MaterializeBudget.estimateBytes(row);
            if (bytes > budget.maxBytes()) {
                throw new BusinessException("节点[" + nodeName + "]需把整份数据读入内存，数据量已超过平台上限 "
                        + budget.maxBytes() + " 字节（约 " + (budget.maxBytes() / (1024 * 1024)) + " MB）；"
                        + "请先在上游过滤或限行缩小数据范围，或改用过滤、映射、去重等流式节点");
            }
            rows.add(row);
        }
        return rows;
    }
}
