package com.openloom.core.domain.notice;

import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 通知接收人DTO（管理端按通知查看接收与已读情况）
 * 用户账号/姓名/部门名查询后批量回填（用户经岗位多对多关联部门，不进SQL投影，与SimpleSysUserDTO的deptNames同模式）；
 * read/readTime：定向通知为接收行列直投，全员公告为exists已读行投影/回填
 */
@Data
@FieldNameConstants
public class NoticeRecipientDTO {
    /**
     * 接收用户ID
     */
    private Long userId;
    /**
     * 工号（用户账号，用户已删除/查不到时为null——定向通知仍保留该行）
     */
    private String account;
    /**
     * 姓名（用户已删除/查不到时为null）
     */
    private String name;
    /**
     * 部门名称列表（经岗位关联，可多部门，回填字段）
     */
    @ColumnIgnore
    private List<String> deptNames;
    /**
     * 是否已读：定向通知=接收行is_read列直投；全员公告=EXISTS(本人is_read=true的接收行)投影计算
     */
    private Boolean read;
    /**
     * 阅读时间（未读为null）：定向通知=接收行read_time列直投；全员公告=按已读行回填
     */
    private LocalDateTime readTime;
}
