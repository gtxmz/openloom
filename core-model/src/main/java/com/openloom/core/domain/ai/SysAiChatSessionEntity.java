package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.ai.proxy.SysAiChatSessionEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * AI聊天会话（用户-应用维度，持久化以便回看历史）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_chat_session", comment = "AI聊天会话（用户-应用维度，持久化以便回看历史）")
@TableIndex(name = "idx_ai_chat_session_user_app", fields = {"userId", "appId", "lastTime"}, comment = "按用户+应用+最后时间读取会话列表")
@EasyAlias("aiChatSession")
@EntityFileProxy
public class SysAiChatSessionEntity extends CompEntity implements ProxyEntityAvailable<SysAiChatSessionEntity, SysAiChatSessionEntityProxy> {
    /**
     * 所属应用id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属应用id")
    private Long appId;
    /**
     * 发起对话的动态页面id（权限校验与溯源用）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "发起对话的动态页面id（权限校验与溯源用）")
    private Long pageId;
    /**
     * 业务类型（按业务对象归档会话时使用，如 onlineComp；普通动态页面对话为空）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "业务类型（如 onlineComp，普通对话为空）")
    private String bizType;
    /**
     * 业务对象id（与业务类型配合使用）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "业务对象id（与业务类型配合使用）")
    private Long bizId;
    /**
     * 会话归属用户id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "会话归属用户id")
    private Long userId;
    /**
     * 会话标题（取首问前若干字符）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "会话标题（取首问前若干字符）")
    private String title;
    /**
     * 最后对话时间（会话列表排序依据）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "最后对话时间（会话列表排序依据）")
    private LocalDateTime lastTime;
}
