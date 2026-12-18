package com.openloom.core.domain.api;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;

@Data
public class SimpleApiClientDTO {
    private Long id;
    /**
     * client的名称
     */
    @NotBlank(message = "参数[名称]不能为空")
    @Length(max = 50, message = "参数[名称]不能大于50个字符")
    private String name;
}
