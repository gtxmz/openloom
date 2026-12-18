package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.ai.proxy.SysAiChatMessageEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI聊天消息（含检索引用与推理内容）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_chat_message", comment = "AI聊天消息（含检索引用与推理内容）")
@TableIndex(name = "idx_ai_chat_message_session", fields = {"sessionId", "seq"}, comment = "按会话+序号读取消息")
@EasyAlias("aiChatMessage")
@EntityFileProxy
public class SysAiChatMessageEntity extends CompEntity implements ProxyEntityAvailable<SysAiChatMessageEntity, SysAiChatMessageEntityProxy> {
    /**
     * 所属会话id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属会话id")
    private Long sessionId;
    /**
     * 消息序号（会话内从0开始递增）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "消息序号（会话内从0开始递增）")
    private Integer seq;
    /**
     * 消息角色（USER=用户，ASSISTANT=AI助手）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "消息角色（USER=用户，ASSISTANT=AI助手）")
    private AiChatRoleEnum role;
    /**
     * 消息文本内容
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "消息文本内容")
    private String content;
    /**
     * 检索引用（JSON数组，含命中块与图片，仅助手消息）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "检索引用（JSON数组，含命中块与图片，仅助手消息）")
    private String references;
    /**
     * 推理内容（reasoning_content，仅助手消息且上游返回时）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "推理内容（reasoning_content，仅助手消息且上游返回时）")
    private String reasoning;
    /**
     * token用量（JSON，仅助手消息且上游返回时）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "token用量（JSON，仅助手消息且上游返回时）")
    private String usage;
    /**
     * 生成该消息的模型标识
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "生成该消息的模型标识")
    private String modelName;
    /**
     * 消息状态（OK=正常完成，INTERRUPTED=被中断，ERROR=出错）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "消息状态（OK=正常完成，INTERRUPTED=被中断，ERROR=出错）")
    private AiChatMessageStatusEnum status;
}
