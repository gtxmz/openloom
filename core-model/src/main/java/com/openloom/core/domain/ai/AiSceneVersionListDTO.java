package com.openloom.core.domain.ai;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI生成场景版本列表出参（不含快照正文）
 */
@Data
public class AiSceneVersionListDTO {
    /**
     * 版本记录id
     */
    private Long id;
    /**
     * 场景id
     */
    private Long sceneId;
    /**
     * 场景键快照
     */
    private String sceneKey;
    /**
     * 版本号
     */
    private Integer version;
    /**
     * 版本状态（DRAFT/PUBLISHED/ARCHIVED）
     */
    private AiSceneStatusEnum status;
    /**
     * 版本创建时间
     */
    private LocalDateTime createTime;
    /**
     * 是否为当前场景指向的版本（供界面标记当前版本）
     */
    private Boolean current;
}
