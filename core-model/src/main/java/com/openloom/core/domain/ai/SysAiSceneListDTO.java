package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;

/**
 * AI生成场景列表出参
 */
@Data
public class SysAiSceneListDTO {
    /**
     * 场景id
     */
    private Long id;
    /**
     * 场景键（租户内唯一）
     */
    @NotBlank(message = "参数[场景键]不能为空")
    @Length(max = 50, message = "参数[场景键]长度不能大于50")
    private String sceneKey;
    /**
     * 场景名称
     */
    @NotBlank(message = "参数[场景名称]不能为空")
    @Length(max = 100, message = "参数[场景名称]长度不能大于100")
    private String name;
    /**
     * 场景说明
     */
    @Length(max = 500, message = "参数[场景说明]长度不能大于500")
    private String description;
    /**
     * 默认对话模型id
     */
    @NotNull(message = "参数[默认模型id]不能为空")
    private Long modelId;
    /**
     * 单次任务步数上限
     */
    @Min(value = 1, message = "参数[步数上限]不能小于1")
    @Max(value = 5000, message = "参数[步数上限]不能大于5000")
    private Integer maxSteps;
    /**
     * 单次任务token上限
     */
    @Min(value = 1, message = "参数[token上限]不能小于1")
    private Integer maxTokensPerRun;
    /**
     * 工具白名单（逗号分隔工具id）
     */
    @Length(max = 1000, message = "参数[工具白名单]长度不能大于1000")
    private String toolWhitelist;
    /**
     * 是否启用
     */
    private Boolean enabled;
    /**
     * 创建时间
     */
    private LocalDateTime createTime;
    /**
     * 当前版本号
     */
    private Integer version;
    /**
     * 当前配置状态（DRAFT=有未发布改动，PUBLISHED=与已发布版本一致）
     */
    private AiSceneStatusEnum status;
    /**
     * 当前生效的已发布版本号（无已发布版本时为空）
     */
    private Integer publishedVersion;
    /**
     * 版本表最大版本号（无版本记录时为0）
     */
    private Integer latestVersion;
    /**
     * 最新版本是否为未发布草稿
     */
    private Boolean hasDraft;
}
