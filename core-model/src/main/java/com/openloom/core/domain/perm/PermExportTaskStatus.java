package com.openloom.core.domain.perm;

import lombok.Getter;

/**
 * 权限导出任务状态
 */
@Getter
public enum PermExportTaskStatus {
    /**
     * 导出中
     */
    RUNNING("导出中"),
    /**
     * 已完成（可下载）
     */
    DONE("已完成"),
    /**
     * 失败
     */
    FAILED("失败");

    /**
     * 展示名
     */
    private final String label;

    PermExportTaskStatus(String label) {
        this.label = label;
    }
}
