package com.openloom.core.domain.bizModule;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * {@link SysBizModuleEntity }
 */
@Data
public class SysBizModuleDTO {
    private Long id;
    @NotBlank(message = "模块名称不能为空")
    @Length(max = 20, message = "模块名称长度不能超过20个字符")
    private String name;
    @NotNull(message = "排序不能为空")
    private Integer sort;
    private Boolean system;
    public SysBizModuleEntity toEntity() {
        return BeanUtils.copyProperties(this,SysBizModuleEntity.class);
    }
}
