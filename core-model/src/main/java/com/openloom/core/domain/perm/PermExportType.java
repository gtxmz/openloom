package com.openloom.core.domain.perm;

import lombok.Getter;

/**
 * 权限导出类型（每个类型对应导出文件中的一个 sheet）
 */
@Getter
public enum PermExportType {
    /**
     * 用户→菜单
     */
    USER_MENU("用户→菜单"),
    /**
     * 菜单→用户
     */
    MENU_USER("菜单→用户"),
    /**
     * 用户→资源
     */
    USER_RES("用户→资源"),
    /**
     * 资源→用户
     */
    RES_USER("资源→用户"),
    /**
     * 用户→业务
     */
    USER_BIZ("用户→业务"),
    /**
     * 业务→用户
     */
    BIZ_USER("业务→用户");

    /**
     * 展示名（同时作为 sheet 名）
     */
    private final String label;

    PermExportType(String label) {
        this.label = label;
    }
}
