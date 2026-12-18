package com.openloom.core.domain.perm;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.perm.proxy.SysPermExportTaskEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 权限导出任务（sys_perm_export_task）：历史持久化记录；运行期进度快照仍走缓存（PermExportTask），本表承担历史与兜底
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_perm_export_task", comment = "权限导出任务")
@TableIndex(name = "perm_export_comp_create_time", fields = {"compId", "createTime"},
        comment = "按公司+创建时间检索导出任务")
@EasyAlias("permExportTask")
@EntityFileProxy
@FieldNameConstants
public class SysPermExportTaskEntity extends CompEntity implements ProxyEntityAvailable<SysPermExportTaskEntity, SysPermExportTaskEntityProxy> {
    /**
     * 发起人用户ID
     */
    @Column(comment = "发起人用户ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long userId;
    /**
     * 发起人姓名（冗余存储，超管不在sys_user表，避免关联查询落空）
     */
    @Column(comment = "发起人姓名（冗余存储）", length = 64)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64)
    private String userName;
    /**
     * 导出类型，逗号分隔，对应 {@link PermExportType}
     */
    @Column(comment = "导出类型（逗号分隔）", length = 255)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255)
    private String types;
    /**
     * 任务状态
     */
    @Column(comment = "任务状态（RUNNING导出中、DONE已完成、FAILED失败）", length = 16, nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 16)
    private PermExportTaskStatus status;
    /**
     * 已处理的导出行数（跨sheet累计）
     */
    @Column(comment = "已处理的导出行数（跨sheet累计）", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long processedRows;
    /**
     * 下载文件名
     */
    @Column(comment = "下载文件名", length = 255)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255)
    private String fileName;
    /**
     * 导出文件ID（文件服务托管，存储可能非本地）
     */
    @Column(comment = "导出文件ID（文件服务托管）")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long fileId;
    /**
     * 失败原因
     */
    @Column(comment = "失败原因", length = 500)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500)
    private String error;
}
