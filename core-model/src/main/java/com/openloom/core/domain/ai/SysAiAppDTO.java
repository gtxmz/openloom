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
import java.util.List;

/**
 * AI应用新增/更新入参
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class SysAiAppDTO extends SysAiAppListDTO {
    /**
     * 系统提示词
     */
    @Length(max = 8000, message = "参数[系统提示词]长度不能大于8000")
    private String systemPrompt;
    /**
     * 检索返回条数（topK）
     */
    @NotNull(message = "参数[检索返回条数]不能为空")
    @Min(value = 1, message = "参数[检索返回条数]不能小于1")
    @Max(value = 20, message = "参数[检索返回条数]不能大于20")
    private Integer topK;
    /**
     * 相似度阈值（低于该值的命中被过滤，0~1）
     */
    private BigDecimal scoreThreshold;
    /**
     * 采样温度（可空则用模型配置）
     */
    private BigDecimal temperature;
    /**
     * 关联的知识库id列表（顺序即展示顺序）
     */
    private List<Long> kbIds;

    /**
     * 转换为实体
     *
     * @return 应用实体
     */
    public SysAiAppEntity toEntity() {
        return BeanUtils.copyProperties(this, SysAiAppEntity.class);
    }
}
