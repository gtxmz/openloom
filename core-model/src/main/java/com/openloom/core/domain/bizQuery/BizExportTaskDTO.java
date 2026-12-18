package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.io.Serializable;

/**
 * 业务导出运行期任务快照（缓存与「进行中任务」出参共用）。
 * <p>进度由异步线程随批刷新到缓存，供前端轮询读取；fileId 为内部凭据，不下发。</p>
 */
@Data
public class BizExportTaskDTO implements Serializable {
    /**
     * 任务ID
     */
    private Long taskId;
    /**
     * 发起人用户ID
     */
    private Long userId;
    /**
     * 发起人姓名（冗余存储）
     */
    private String userName;
    /**
     * 发起人账号（仅运行期快照，供并发冲突提示展示）
     */
    private String account;
    /**
     * 导出数据模型ID
     */
    private Long modelId;
    /**
     * 模型名称（冗余存储）
     */
    private String modelName;
    /**
     * 导出方案ID（为空表示模型直查）
     */
    private Long planId;
    /**
     * 方案名称（冗余存储）
     */
    private String planName;
    /**
     * 取数方式（MODEL=模型直查 / HOOK=钩子加工 / SCRIPT=查询脚本；准备阶段为空）
     */
    private String mode;
    /**
     * 任务状态
     */
    private BizExportTaskStatus status;
    /**
     * 已处理的导出行数
     */
    private Long processedRows;
    /**
     * 下载文件名（完成后才有值）
     */
    private String fileName;
    /**
     * 失败原因
     */
    private String error;
}
