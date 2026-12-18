package com.openloom.core.domain.ai;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI知识库新增/更新入参
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class SysAiKbDTO extends SysAiKbListDTO {
    /**
     * 分块大小（字符数）
     */
    @NotNull(message = "参数[分块大小]不能为空")
    @Min(value = 50, message = "参数[分块大小]不能小于50")
    @Max(value = 4000, message = "参数[分块大小]不能大于4000")
    private Integer chunkSize;
    /**
     * 分块重叠字符数
     */
    @NotNull(message = "参数[分块重叠字符数]不能为空")
    @Min(value = 0, message = "参数[分块重叠字符数]不能小于0")
    @Max(value = 2000, message = "参数[分块重叠字符数]不能大于2000")
    private Integer chunkOverlap;

    /**
     * 转换为实体
     *
     * @return 知识库实体
     */
    public SysAiKbEntity toEntity() {
        return BeanUtils.copyProperties(this, SysAiKbEntity.class);
    }
}
