package com.openloom.core.domain.perm;

import lombok.Getter;

@Getter
public enum PermOpType {
    PROHIBIT,//禁用某个菜单的权限
    CANCEL_PROHIBIT,//取消对于某个菜单的权限禁用
    AUTHORIZE//授予某个菜单的权限
}
