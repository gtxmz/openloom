package com.openloom.core.domain.notice;


import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Size;

import java.time.LocalDateTime;
import java.util.List;

@Data
@FieldNameConstants
public class SysNoticeDTO {
    private Long id;
    @NotNull(message = "类型不能为空")
    private NoticeType type;
    /**
     * 来源，对应 {@link NoticeSource}；为空时由服务端按调用入口判定（管理界面=MANUAL，流程脚本=FLOW），
     * 编辑场景一律沿用库中原值
     */
    private NoticeSource source;
    @NotBlank(message = "标题不能为空")
    private String title;
    @NotBlank(message = "内容不能为空")
    private String content;
    private String routePath;
    /**
     * 接收范围类型，为空时由服务端按是否公开推导默认值
     */
    private NoticeScopeType scopeType;
    /**
     * 接收范围原始ID，逗号分隔（scopeType=DEPT存部门ID，USER存用户ID，ALL为空）
     */
    private String scopeIds;
    /**
     * 接收范围的ID列表（部门ID），不落主表，仅发送/编辑时使用
     */
    @ColumnIgnore
    @Size(max = 99, message = "选择的部门数量不能超过99")
    private List<Long> deptIds;
    /**
     * 接收范围的ID列表（用户ID），不落主表，仅发送/编辑时使用
     */
    @ColumnIgnore
    @Size(max = 99, message = "选择的用户数量不能超过99")
    private List<Long> userIds;
    private Boolean urgent;
    private LocalDateTime urgentExp;
    private Boolean top;
    private Integer topSort;
    private Boolean enable;
    private Boolean isPublic;
    /**
     * 流程任务ID（任务处理类消息关联任务；人工发送不传）
     */
    private Long flowTaskId;
    /**
     * 流程实例ID（查看实例详情批量置读用；人工发送不传）
     */
    private Long flowInstanceId;

    public SysNoticeEntity toEntity() {
        var entity = new SysNoticeEntity();
        entity.setId(id);
        entity.setType(type);
        entity.setSource(source);
        entity.setTitle(title);
        entity.setContent(content);
        entity.setRoutePath(routePath);
        entity.setScopeType(scopeType);
        entity.setUrgent(urgent);
        entity.setUrgentExp(urgentExp);
        entity.setTop(top);
        entity.setTopSort(topSort);
        entity.setEnable(enable);
        entity.setIsPublic(isPublic);
        entity.setFlowTaskId(flowTaskId);
        entity.setFlowInstanceId(flowInstanceId);
        return entity;
    }
}
