package com.openloom.dataflow.engine;

import java.util.List;

/**
 * 数据批：通道中流动的调度单元。
 * <p>批只影响取数与调用粒度，不参与业务计数；行数、采样、循环次数等口径一律按行。</p>
 *
 * @param number 批号（本数据集内从 0 连续）
 * @param rows   批内行（只读）
 * @since 0.0.1
 */
public record Batch(long number, List<Row> rows) {

    /**
     * 默认批大小（内存数据集切批与未显式指定时的兜底）
     */
    public static final int DEFAULT_SIZE = 500;

    /**
     * 批内行数
     *
     * @return 行数
     */
    public int size() {
        return rows.size();
    }
}
