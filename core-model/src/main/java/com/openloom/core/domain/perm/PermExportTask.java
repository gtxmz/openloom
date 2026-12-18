package com.openloom.core.domain.perm;

import lombok.Data;

import java.util.List;

/**
 * 权限导出异步任务记录（存于缓存，TTL内有效）
 */
@Data
public class PermExportTask {
    /**
     * 任务ID（雪花ID，出参经全局 longAsString 配置转为字符串）
     */
    private Long taskId;
    /**
     * 发起人用户ID（查询进度/下载文件时校验归属）
     */
    private Long userId;
    /**
     * 发起人姓名（当前任务面板展示用）
     */
    private String userName;
    /**
     * 导出的类型列表
     */
    private List<PermExportType> types;
    /**
     * 任务状态
     */
    private PermExportTaskStatus status;
    /**
     * 当前正在导出的类型名（运行中时展示进度用）
     */
    private String currentType;
    /**
     * 已处理的导出行数（跨sheet累计；总行数未知，不展示百分比进度）
     */
    private Integer processedRows;
    /**
     * 失败原因
     */
    private String error;
    /**
     * 下载文件名
     */
    private String fileName;
    /**
     * 导出文件ID（文件服务托管，仅内部使用不下发；下载凭 taskId 校验归属后由文件服务流式回写）
     */
    private Long fileId;
}
