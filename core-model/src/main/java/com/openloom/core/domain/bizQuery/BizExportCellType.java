package com.openloom.core.domain.bizQuery;

/**
 * 导出列的单元格展示类型（仅导出方案的可配置项）。
 * <p>图片列把存文件ID的字段内嵌为图片，文件列输出文件名与下载链接；
 * 未标记的列一律按文本导出。图片/文件只对模型字段类型为 ID 或数组的列开放。</p>
 */
public enum BizExportCellType {
    /**
     * 文本（默认）
     */
    TEXT,
    /**
     * 图片：单元格内嵌图片，读取失败时降级为下载链接
     */
    IMAGE,
    /**
     * 文件：单元格输出文件名与下载链接
     */
    FILE
}
