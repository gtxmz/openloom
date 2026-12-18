package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.bizQuery.proxy.SysBizExportTaskEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务列表导出任务（sys_biz_export_task）：历史持久化记录；运行期进度快照走缓存（BizExportTaskDTO），本表承担历史与兜底。
 * <p>导出为全局互斥操作，但记录与文件仅发起人本人可见；请求参数以 JSON 快照落库，异步线程据此重建导出请求。</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_export_task", comment = "业务列表导出任务")
@TableIndex(name = "biz_export_comp_create_time", fields = {"compId", "createTime"},
        comment = "按公司+创建时间检索导出任务")
@TableIndex(name = "biz_export_comp_user_create_time", fields = {"compId", "userId", "createTime"},
        comment = "按公司+发起人+创建时间检索本人导出任务")
@EasyAlias("bizExportTask")
@EntityFileProxy
@FieldNameConstants
public class SysBizExportTaskEntity extends CompEntity implements ProxyEntityAvailable<SysBizExportTaskEntity, SysBizExportTaskEntityProxy> {
    /**
     * 发起人用户ID
     */
    @Column(comment = "发起人用户ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "发起人用户ID")
    private Long userId;
    /**
     * 发起人姓名（冗余存储，超管不在sys_user表，避免关联查询落空）
     */
    @Column(comment = "发起人姓名（冗余存储）", length = 64)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "发起人姓名（冗余存储）")
    private String userName;
    /**
     * 导出数据模型ID
     */
    @Column(comment = "导出数据模型ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "导出数据模型ID")
    private Long modelId;
    /**
     * 模型名称（冗余存储，避免改名后历史记录不可读）
     */
    @Column(comment = "模型名称（冗余存储）", length = 200)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "模型名称（冗余存储）")
    private String modelName;
    /**
     * 导出方案ID（为空表示模型直查）
     */
    @Column(comment = "导出方案ID")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "导出方案ID")
    private Long planId;
    /**
     * 方案名称（冗余存储）
     */
    @Column(comment = "方案名称（冗余存储）", length = 200)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "方案名称（冗余存储）")
    private String planName;
    /**
     * 任务状态
     */
    @Column(comment = "任务状态（RUNNING导出中、DONE已完成、FAILED失败）", length = 16, nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 16, comment = "任务状态（RUNNING导出中、DONE已完成、FAILED失败）")
    private BizExportTaskStatus status;
    /**
     * 已处理的导出行数
     */
    @Column(comment = "已处理的导出行数", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "已处理的导出行数")
    private Long processedRows;
    /**
     * 导出请求快照（JSON，异步线程据此重建请求）
     */
    @Column(comment = "导出请求快照（JSON）")
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "导出请求快照（JSON）")
    private String requestJson;
    /**
     * 下载文件名
     */
    @Column(comment = "下载文件名", length = 255)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "下载文件名")
    private String fileName;
    /**
     * 导出文件ID（文件服务托管，存储可能非本地）
     */
    @Column(comment = "导出文件ID（文件服务托管）")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "导出文件ID（文件服务托管）")
    private Long fileId;
    /**
     * 失败原因
     */
    @Column(comment = "失败原因", length = 500)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "失败原因")
    private String error;
}
