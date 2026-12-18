package com.openloom.core.event.user;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.user.SysUserMenuEntity;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * 用户与菜单关联信息变更事件
 */
public record UserMenuEvent(@NonNull BusinessType type, @NonNull List<SysUserMenuEntity> userMenuList) {
}
