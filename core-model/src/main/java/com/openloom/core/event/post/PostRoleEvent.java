package com.openloom.core.event.post;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 岗位与角色关联信息变更事件
 */
public record PostRoleEvent(@NonNull BusinessType type, @NonNull Long postId, @NonNull Long roleId) {
}
