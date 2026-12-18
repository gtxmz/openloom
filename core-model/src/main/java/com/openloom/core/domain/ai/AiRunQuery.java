package com.openloom.core.domain.ai;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI生成任务分页查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiRunQuery extends SortPageInfo {
    /**
     * 场景键（可空，过滤条件）
     */
    private String sceneKey;
    /**
     * 业务类型（可空，过滤条件）
     */
    private String bizType;
    /**
     * 业务对象id（可空，过滤条件）
     */
    private Long bizId;
    /**
     * 执行状态（可空，过滤条件）
     */
    private AiRunStatusEnum status;
}
