package com.openloom.core.domain.config;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

@Data
public class SimpleConfigDTO {
    @NotNull(message = "id不能为空")
    private Long id;
    private String value;
}
