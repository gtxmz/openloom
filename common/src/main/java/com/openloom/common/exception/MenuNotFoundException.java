package com.openloom.common.exception;

public class MenuNotFoundException extends BusinessException {
    public MenuNotFoundException() {
        super("未找到菜单");
    }

    public MenuNotFoundException(Long menuId) {
        super("未找到菜单", "菜单ID[" + menuId + "]");
    }
}
