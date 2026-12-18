package com.openloom.core.domain.role;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

@Data
public class RoleUpdate {
    @NotNull(message = "id不能为空")
    private Long id;
    private Boolean enable;
    private Boolean global;
}
