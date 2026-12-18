package com.openloom.core.domain.ai;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.math.BigDecimal;

/**
 * AI模型新增/更新入参
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class SysAiModelDTO extends SysAiModelListDTO {
    /**
     * 调用密钥（更新时为空表示不修改）
     */
    @Length(max = 500, message = "参数[调用密钥]长度不能大于500")
    private String apiKey;
    /**
     * 对话接口路径（默认 /chat/completions）
     */
    @Length(max = 200, message = "参数[对话接口路径]长度不能大于200")
    private String chatPath;
    /**
     * 向量化接口路径（默认 /embeddings）
     */
    @Length(max = 200, message = "参数[向量化接口路径]长度不能大于200")
    private String embeddingPath;
    /**
     * 采样温度（默认0.7）
     */
    private BigDecimal temperature;
    /**
     * 核采样（默认1）
     */
    private BigDecimal topP;
    /**
     * 单次生成最大token数（可空，由上游默认）
     */
    @Min(value = 1, message = "参数[最大token数]不能小于1")
    private Integer maxTokens;

    /**
     * 转换为实体
     *
     * @return 模型实体
     */
    public SysAiModelEntity toEntity() {
        return BeanUtils.copyProperties(this, SysAiModelEntity.class);
    }
}
