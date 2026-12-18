package com.openloom.core.domain.menu;

import lombok.Getter;

@Getter
public enum MenuType {
    DIR,//目录
    MENU,//普通菜单
    BTN,//权限按钮
    FINE_REPORT,//帆软报表
    DYNAMIC_PAGE,//动态页面（由页面设计器完成设计的页面）
}
