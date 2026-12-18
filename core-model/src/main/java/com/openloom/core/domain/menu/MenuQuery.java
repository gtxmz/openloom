package com.openloom.core.domain.menu;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

@Data
public class MenuQuery {
    private String path;
    private String title;
    private String component;
    @NotNull(message = "平台不能为空")
    private MenuPlatform platform;
    private String perms;
    private MenuType type;
    private Boolean isHide;
    private Boolean enable;
    private Long userId;
}
