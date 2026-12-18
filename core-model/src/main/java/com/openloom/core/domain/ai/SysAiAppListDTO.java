package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI应用列表/详情出参
 */
@Data
public class SysAiAppListDTO {
    /**
     * 应用id
     */
    private Long id;
    /**
     * 应用名称
     */
    @NotBlank(message = "参数[应用名称]不能为空")
    @Length(max = 100, message = "参数[应用名称]长度不能大于100")
    private String name;
    /**
     * 应用描述
     */
    @Length(max = 500, message = "参数[应用描述]长度不能大于500")
    private String description;
    /**
     * 对话模型id（DIALOG类型模型）
     */
    @NotNull(message = "参数[对话模型]不能为空")
    private Long modelId;
    /**
     * 应用状态（DRAFT=草稿，PUBLISHED=已发布）
     */
    private AiAppStatusEnum status;
}
