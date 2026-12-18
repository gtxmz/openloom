package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI生成任务创建入参
 */
@Data
public class AiRunCreateDTO {
    /**
     * 场景键（须对应已启用的场景配置）
     */
    @NotBlank(message = "参数[场景键]不能为空")
    @Length(max = 50, message = "参数[场景键]长度不能大于50")
    private String sceneKey;
    /**
     * 业务类型（与业务对象id配合定位生成对象）
     */
    @NotBlank(message = "参数[业务类型]不能为空")
    @Length(max = 50, message = "参数[业务类型]长度不能大于50")
    private String bizType;
    /**
     * 业务对象id
     */
    @NotNull(message = "参数[业务对象id]不能为空")
    private Long bizId;
    /**
     * 用户需求原文
     */
    @NotBlank(message = "参数[需求原文]不能为空")
    private String prompt;
    /**
     * 使用的对话模型id（DIALOG类型模型；为空时取场景配置的默认模型）
     */
    private Long modelId;
    /**
     * 父任务id（续跑时指向上一轮任务，首轮为空）
     */
    private Long parentRunId;
}
