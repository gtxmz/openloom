package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 业务导出历史行出参DTO。
 * <p>实体基类 Entity 的审计字段标有 @JsonField(encode=false)，JSON 序列化时被剔除，
 * 直接返回实体前端拿不到导出时间，故出参走本DTO；fileId 为内部下载凭据，不在出参范围。</p>
 */
@Data
public class SysBizExportTaskDTO implements Serializable {
    /**
     * 任务ID
     */
    private Long id;
    /**
     * 发起人用户ID
     */
    private Long userId;
    /**
     * 发起人姓名（冗余存储）
     */
    private String userName;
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
     * 任务状态
     */
    private BizExportTaskStatus status;
    /**
     * 已处理的导出行数
     */
    private Long processedRows;
    /**
     * 下载文件名
     */
    private String fileName;
    /**
     * 失败原因
     */
    private String error;
    /**
     * 导出时间（任务创建时间）
     */
    private LocalDateTime createTime;
    /**
     * 最后进度刷新时间
     */
    private LocalDateTime updateTime;

    /**
     * 由持久化实体转换（手工映射，实体审计字段不参与 JSON 序列化）
     *
     * @param row 任务持久化行
     * @return 出参DTO
     */
    public static SysBizExportTaskDTO from(SysBizExportTaskEntity row) {
        var dto = new SysBizExportTaskDTO();
        dto.setId(row.getId());
        dto.setUserId(row.getUserId());
        dto.setUserName(row.getUserName());
        dto.setModelId(row.getModelId());
        dto.setModelName(row.getModelName());
        dto.setPlanId(row.getPlanId());
        dto.setPlanName(row.getPlanName());
        dto.setStatus(row.getStatus());
        dto.setProcessedRows(row.getProcessedRows());
        dto.setFileName(row.getFileName());
        dto.setError(row.getError());
        dto.setCreateTime(row.getCreateTime());
        dto.setUpdateTime(row.getUpdateTime());
        return dto;
    }
}
