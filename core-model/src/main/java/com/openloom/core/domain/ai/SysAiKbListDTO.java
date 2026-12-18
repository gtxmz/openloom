package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI知识库列表/详情出参
 */
@Data
public class SysAiKbListDTO {
    /**
     * 知识库id
     */
    private Long id;
    /**
     * 知识库名称
     */
    @NotBlank(message = "参数[知识库名称]不能为空")
    @Length(max = 100, message = "参数[知识库名称]长度不能大于100")
    private String name;
    /**
     * 知识库描述
     */
    @Length(max = 500, message = "参数[知识库描述]长度不能大于500")
    private String description;
    /**
     * 向量化模型id（EMBEDDING类型模型）
     */
    @NotNull(message = "参数[向量化模型]不能为空")
    private Long embeddingModelId;
    /**
     * 向量维度（取自向量化模型配置，用于索引快照校验）
     */
    private Integer dim;
}
