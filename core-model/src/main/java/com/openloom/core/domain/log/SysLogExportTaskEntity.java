package com.openloom.core.domain.log;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.log.proxy.SysLogExportTaskEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 进程日志导出任务（sys_log_export_task）：全局单任务，仅超级管理员可用，任务与结果保留 24 小时。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_log_export_task", comment = "进程日志导出任务")
@TableIndex(name = "log_export_status_update_time", fields = {"status", "updateTime"},
        comment = "按状态与更新时间清扫中断任务")
@TableIndex(name = "log_export_create_time", fields = {"createTime"},
        comment = "按创建时间检索导出历史")
@EasyAlias("logExportTask")
@EntityFileProxy
@FieldNameConstants
public class SysLogExportTaskEntity extends Entity implements ProxyEntityAvailable<SysLogExportTaskEntity, SysLogExportTaskEntityProxy> {
    @Column(comment = "发起人用户ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "发起人用户ID")
    private Long userId;
    @Column(comment = "发起人姓名", length = 64)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "发起人姓名")
    private String userName;
    @Column(comment = "发起人账号", length = 64)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "发起人账号")
    private String account;
    @Column(comment = "导出模式（SINGLE/CLUSTER）", length = 16, nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 16, comment = "导出模式（SINGLE/CLUSTER）")
    private String mode;
    @Column(comment = "起始日期（yyyy-MM-dd）", length = 10)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "起始日期（yyyy-MM-dd）")
    private String dateFrom;
    @Column(comment = "结束日期（yyyy-MM-dd）", length = 10)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "结束日期（yyyy-MM-dd）")
    private String dateTo;
    @Column(comment = "任务状态", length = 16, nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 16, comment = "任务状态")
    private LogExportTaskStatus status;
    @Column(comment = "导出阶段", length = 16, nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 16, comment = "导出阶段")
    private LogExportStage stage;
    @Column(comment = "已处理字节数", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "已处理字节数")
    private Long processedBytes;
    @Column(comment = "总字节数", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "总字节数")
    private Long totalBytes;
    @Column(comment = "已处理行数", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "已处理行数")
    private Long processedLines;
    @Column(comment = "参与导出节点数")
    @TableColumn(kind = DynamicColumnKind.INT, comment = "参与导出节点数")
    private Integer nodeCount;
    @Column(comment = "无匹配日志节点数")
    @TableColumn(kind = DynamicColumnKind.INT, comment = "无匹配日志节点数")
    private Integer emptyNodeCount;
    @Column(comment = "节点ID列表", length = 1000)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "节点ID列表")
    private String nodeIds;
    @Column(comment = "下载文件名", length = 255)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "下载文件名")
    private String fileName;
    @Column(comment = "导出文件大小（字节）")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "导出文件大小（字节）")
    private Long fileSize;
    @Column(comment = "导出文件ID（文件服务托管）")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "导出文件ID（文件服务托管）")
    private Long fileId;
    @Column(comment = "完成时间")
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "完成时间")
    private java.time.LocalDateTime finishTime;
    @Column(comment = "结果过期时间")
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "结果过期时间")
    private java.time.LocalDateTime expireTime;
    @Column(comment = "失败原因", length = 500)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "失败原因")
    private String error;
}
