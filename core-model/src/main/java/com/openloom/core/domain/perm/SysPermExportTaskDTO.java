package com.openloom.core.domain.perm;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import com.openloom.core.kernel.base.Entity;

/**
 * 权限导出任务出参DTO：实体基类Entity的审计字段（createTime/updateTime等）标有@JsonField(encode=false)，
 * JSON序列化时被直接剔除，若直接返回SysPermExportTaskEntity则前端拿不到导出时间，故出参须走本DTO。
 * 不继承Entity以避免再次吃到该剔除；fileId为内部下载凭据，不在出参范围。
 */
@Data
public class SysPermExportTaskDTO implements Serializable {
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
     * 导出类型，逗号分隔，对应 {@link PermExportType}
     */
    private String types;
    /**
     * 任务状态
     */
    private PermExportTaskStatus status;
    /**
     * 已处理的导出行数（跨sheet累计）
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
     * 由持久化实体转换（手工映射，实体审计字段不参与JSON序列化）
     *
     * @param row 任务持久化行
     * @return 出参DTO
     */
    public static SysPermExportTaskDTO from(SysPermExportTaskEntity row) {
        var dto = new SysPermExportTaskDTO();
        dto.setId(row.getId());
        dto.setUserId(row.getUserId());
        dto.setUserName(row.getUserName());
        dto.setTypes(row.getTypes());
        dto.setStatus(row.getStatus());
        dto.setProcessedRows(row.getProcessedRows());
        dto.setFileName(row.getFileName());
        dto.setError(row.getError());
        dto.setCreateTime(row.getCreateTime());
        dto.setUpdateTime(row.getUpdateTime());
        return dto;
    }
}
