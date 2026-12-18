package com.openloom.core.domain.notice;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Navigate;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.notice.proxy.SysNoticeUserEntityProxy;
import com.openloom.core.domain.user.SysUserEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_notice_user", comment = "通知的接收人与已读记录")
@TableIndex(name = "notice_user_user_notice", fields = {"userId", "noticeId"}, unique = true,
        comment = "唯一约束（照抄现库）：一个用户对一条通知只保留一条接收记录")
@TableIndex(name = "notice_user_user_read", fields = {"userId", "isRead"},
        comment = "按用户+已读状态拉取未读通知列表")
@TableIndex(name = "notice_user_notice", fields = {"noticeId"},
        comment = "按通知统计/删除接收人记录")
@TableIndex(name = "notice_user_read_time", fields = {"isRead", "readTime"},
        comment = "按已读状态+阅读时间清理过期流程消息")
@EasyAlias("noticeUser")
@EntityFileProxy
@FieldNameConstants
public class SysNoticeUserEntity extends CompEntity implements ProxyEntityAvailable<SysNoticeUserEntity , SysNoticeUserEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, comment = "通知ID，对应sys_notice表的id")
    private Long noticeId;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.noticeId)
    private SysNoticeEntity notice;
    @TableColumn(kind = DynamicColumnKind.ID, comment = "接收用户ID，对应sys_user表的id")
    private Long userId;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.userId)
    private SysUserEntity user;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否已读（0未读1已读）")
    private Boolean isRead;
    /**
     * 阅读时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "阅读时间")
    private LocalDateTime readTime;
}
