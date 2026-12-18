package com.openloom.core.event.role;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 角色与菜单关联信息变更事件
 */
public record RoleMenuEvent(@NonNull BusinessType type, @NonNull Long roleId, @NonNull Long menuId) {
}
