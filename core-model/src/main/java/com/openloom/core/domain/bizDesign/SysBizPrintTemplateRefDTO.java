package com.openloom.core.domain.bizDesign;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 打印模板绑定关系DTO
 * <p>{@link SysBizPrintTemplateRefEntity}</p>
 *
 */
@Data
public class SysBizPrintTemplateRefDTO {
    /**
     * 主键ID
     */
    private Long id;
    /**
     * 打印模板ID
     */
    @NotNull(message = "打印模板ID不能为空")
    private Long templateId;
    /**
     * 绑定类型：VIEW/NODE/FLOW/MENU
     */
    @NotBlank(message = "绑定类型不能为空")
    private String refType;
    /**
     * 绑定目标ID
     */
    @NotBlank(message = "绑定目标ID不能为空")
    private String refId;
    /**
     * 触发上下文标识
     */
    private String context;
    /**
     * 是否启用
     */
    @NotNull(message = "是否启用不能为空")
    private Boolean enable;

    /**
     * 转换为实体
     *
     * @return 打印模板绑定关系实体
     */
    public SysBizPrintTemplateRefEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizPrintTemplateRefEntity.class);
    }
}
