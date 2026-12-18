package com.openloom.core.event.user;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.user.SysUserRoleEntity;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * 用户与角色关联信息变更事件
 */
public record UserRoleEvent(@NonNull BusinessType type, @NonNull List<SysUserRoleEntity> userRoleList) {
}
