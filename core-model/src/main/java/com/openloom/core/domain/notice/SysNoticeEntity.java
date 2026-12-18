package com.openloom.core.domain.notice;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.notice.proxy.SysNoticeEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_notice", comment = "公告与消息通知")
@TableIndex(name = "notice_type_enable_create_time", fields = {"type", "enable", "createTime"},
        comment = "公告列表与未读数统计主路径")
@TableIndex(name = "notice_flow_task", fields = {"flowTaskId"}, comment = "按流程任务反查待办消息（查看任务后自动已读）")
@TableIndex(name = "notice_flow_instance", fields = {"flowInstanceId"}, comment = "按流程实例反查待办消息（查看实例后自动已读）")
@TableIndex(name = "notice_source_create_time", fields = {"source", "createTime"},
        comment = "按来源+创建时间清理过期流程消息")
@EasyAlias("notice")
@EntityFileProxy
@FieldNameConstants
public class SysNoticeEntity extends CompEntity implements ProxyEntityAvailable<SysNoticeEntity, SysNoticeEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "类型（ANNOUNCEMENT公告、MESSAGE消息通知）")
    private NoticeType type;
    /**
     * 来源，对应 {@link NoticeSource}（通知管理界面只展示人工发送的，工作流自动推送的消息不在其中维护）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10,
            comment = "来源，对应 {@link NoticeSource}（通知管理界面只展示人工发送的，工作流自动推送的消息不在其中维护）")
    private NoticeSource source;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "标题")
    private String title;
    @Column(comment = "内容（富文本）")
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT)
    private String content;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "点击通知后跳转的路由路径")
    private String routePath;
    /**
     * 接收范围类型，对应 {@link NoticeScopeType}
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "接收范围类型，对应 {@link NoticeScopeType}")
    private NoticeScopeType scopeType;
    /**
     * 接收范围原始ID，逗号分隔（scopeType=DEPT存部门ID，USER存用户ID，ALL为空）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000,
            comment = "接收范围原始ID，逗号分隔（scopeType=DEPT存部门ID，USER存用户ID，ALL为空）")
    private String scopeIds;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否紧急通知（会弹窗）")
    private Boolean urgent;
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "紧急通知的过期时间（超过该时间后不会有弹窗）")
    private LocalDateTime urgentExp;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否置顶")
    private Boolean top;
    @TableColumn(kind = DynamicColumnKind.INT, comment = "置顶的排序")
    private Integer topSort;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否全员公开（为1时可见性不依赖接收人记录）")
    private Boolean isPublic;
    /**
     * 流程任务ID：任务处理类消息（待办/退回重提/超时提醒）关联的任务，查看任务后自动已读；人工消息为空
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "流程任务ID：任务处理类消息关联的任务，查看任务后自动已读；人工消息为空")
    private Long flowTaskId;
    /**
     * 流程实例ID：查看流程实例详情时批量置读该用户待办消息用；人工消息为空
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "流程实例ID：查看流程实例详情时批量置读该用户待办消息用；人工消息为空")
    private Long flowInstanceId;
}
