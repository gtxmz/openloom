package com.openloom.core.domain.menu;

import lombok.Data;

import java.util.List;

/**
 * 菜单、按钮权限数据结构
 */
@Data
public class MenuPerms {
    private List<SysMenuRouterDTO> menuList;
    private List<String> btnList;
    private Boolean isSuperAdmin;
    //private Boolean isAdmin;
}
