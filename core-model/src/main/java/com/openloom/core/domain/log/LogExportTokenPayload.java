package com.openloom.core.domain.log;

import lombok.Data;

import java.io.Serializable;

/**
 * 内部拉流一次性令牌载荷（缓存中保存，绑定任务、目标节点、来源IP与到期时间）
 */
@Data
public class LogExportTokenPayload implements Serializable {
    /**
     * 任务ID
     */
    private Long taskId;
    /**
     * 目标节点ID
     */
    private String nodeId;
    /**
     * 到期时间（毫秒时间戳）
     */
    private Long expireAt;
    /**
     * 协调节点来源IP
     */
    private String ip;
}
