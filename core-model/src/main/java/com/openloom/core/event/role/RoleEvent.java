package com.openloom.core.event.role;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 角色信息变更事件
 */
public record RoleEvent(@NonNull BusinessType type, @NonNull Long roleId) {
}
