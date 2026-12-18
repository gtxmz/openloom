package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI生成任务列表出参
 */
@Data
public class AiRunListDTO {
    /**
     * 任务id
     */
    private Long id;
    /**
     * 场景键
     */
    private String sceneKey;
    /**
     * 业务类型
     */
    private String bizType;
    /**
     * 业务对象id
     */
    private Long bizId;
    /**
     * 用户需求原文
     */
    private String prompt;
    /**
     * 使用的对话模型id
     */
    private Long modelId;
    /**
     * 模型标识快照
     */
    private String modelName;
    /**
     * 执行状态
     */
    private AiRunStatusEnum status;
    /**
     * 步骤数
     */
    private Integer stepCount;
    /**
     * 输入token累计（仅精确usage）
     */
    private Integer inputTokens;
    /**
     * 输出token累计（仅精确usage）
     */
    private Integer outputTokens;
    /**
     * 开始时间
     */
    private LocalDateTime startedAt;
    /**
     * 结束时间
     */
    private LocalDateTime endedAt;
    /**
     * 失败归因分类
     */
    private AiRunFailCategoryEnum failCategory;
    /**
     * 失败详情
     */
    private String errorMessage;
    /**
     * 创建时间
     */
    private LocalDateTime createTime;
    /**
     * 场景版本号快照（发起时场景的已发布版本）
     */
    private Integer sceneVersion;
    /**
     * 父任务id（续跑时指向上一轮任务）
     */
    private Long parentRunId;
    /**
     * 最后活动时间
     */
    private LocalDateTime lastActiveAt;
    /**
     * 是否疑似失效（执行中但长时间无活动，由后端按阈值计算）
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private Boolean stale;
}
