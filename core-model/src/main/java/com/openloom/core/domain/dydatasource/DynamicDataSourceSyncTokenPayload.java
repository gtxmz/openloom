package com.openloom.core.domain.dydatasource;

import lombok.Data;

import java.io.Serializable;

/**
 * 动态数据源节点间同步一次性令牌载荷（缓存中保存，绑定数据源、目标节点、动作与到期时间）
 */
@Data
public class DynamicDataSourceSyncTokenPayload implements Serializable {
    /**
     * 动态数据源ID
     */
    private Long dataSourceId;
    /**
     * 目标节点ID
     */
    private String targetNodeId;
    /**
     * 动作：prepare/rollback
     */
    private String action;
    /**
     * 到期时间（毫秒时间戳）
     */
    private Long expireAt;
}
