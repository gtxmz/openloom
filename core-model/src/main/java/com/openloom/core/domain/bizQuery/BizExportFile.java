package com.openloom.core.domain.bizQuery;

/**
 * 业务数据导出文件句柄：xlsx 已生成并移交文件服务托管，临时文件已清理。
 * <p>控制器拿到句柄后只负责下发与用后删除，不再持有文件内容。</p>
 *
 * @param fileId   文件服务中的文件ID
 * @param fileName 下发文件名（含扩展名）
 */
public record BizExportFile(Long fileId, String fileName) {
}
