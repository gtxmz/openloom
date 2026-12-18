package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * 场景配置快照（发布/回滚与生成任务启动共用，只含影响生成行为的字段）
 */
@Data
public class AiSceneSnapshotDTO {
    /**
     * 快照对应的版本号（仅读取时回填，入库 JSON 不依赖该字段）
     */
    private Integer version;
    /**
     * 默认对话模型id
     */
    private Long modelId;
    /**
     * 系统提示词
     */
    private String systemPrompt;
    /**
     * 单次任务步数上限
     */
    private Integer maxSteps;
    /**
     * 单次任务token上限
     */
    private Integer maxTokensPerRun;
    /**
     * 工具白名单
     */
    private String toolWhitelist;
    /**
     * 策略覆盖（JSON）
     */
    private String policyJson;
}
