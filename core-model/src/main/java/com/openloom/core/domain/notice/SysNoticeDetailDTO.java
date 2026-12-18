package com.openloom.core.domain.notice;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 通知详情专用结果DTO：user/time由详情查询单条SQL联表投影直出，无额外查询；
 * 本类不会作为select(本类.class)的整体映射目标，故user/time无需@ColumnIgnore（.as()属性解析依赖它们参与映射）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@FieldNameConstants
public class SysNoticeDetailDTO extends SysNoticeDTO {
    /**
     * 最后操作人的展示名“用户名(昵称)”，操作人取update_by（为空则create_by），
     * 联sys_user（含已删除，追加“(已删除)”）未命中再联sys_admin，由SQL投影直出
     */
    private String user;
    /**
     * 最后操作时间（update_time，为空则create_time），由SQL投影直出
     */
    private LocalDateTime time;
}
