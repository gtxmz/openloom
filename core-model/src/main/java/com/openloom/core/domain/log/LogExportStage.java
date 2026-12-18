package com.openloom.core.domain.log;

/**
 * 进程日志导出阶段
 */
public enum LogExportStage {
    /**
     * 准备阶段
     */
    PREPARING,
    /**
     * 拉取合并阶段
     */
    MERGING,
    /**
     * 保存压缩包阶段
     */
    SAVING,
    /**
     * 完成
     */
    DONE,
    /**
     * 失败
     */
    FAILED;

    /**
     * 阶段文案
     *
     * @return 中文文案
     */
    public String label() {
        return switch (this) {
            case PREPARING -> "准备中";
            case MERGING -> "拉取合并中";
            case SAVING -> "保存压缩包中";
            case DONE -> "已完成";
            case FAILED -> "已失败";
        };
    }
}
