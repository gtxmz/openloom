package com.openloom.dataflow.engine;

/**
 * 运行限额：单次运行的行数/时间上限（写节点分批、读节点取样、同步 API 超时共用）。
 *
 * @param sampleRows 试运行/读取节点强制取样行数（0=不限）
 * @param maxRowsPerNode 单节点处理行数上限（0=不限）
 * @param writeBatchSize 写节点单批行数
 * @since 0.0.1
 */
public record RunLimits(int sampleRows, long maxRowsPerNode, int writeBatchSize) {

    /**
     * 正式运行默认限额
     */
    public static final RunLimits DEFAULT = new RunLimits(0, 0L, 500);

    /**
     * 试运行默认限额：全量读取（不取样，保证聚合/关联结果与正式运行一致），写节点按 dry-run 处理
     *
     * @return 试运行限额
     */
    public static RunLimits forTestRun() {
        return new RunLimits(0, 0L, 200);
    }
}
