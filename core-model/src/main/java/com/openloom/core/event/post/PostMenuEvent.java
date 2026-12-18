package com.openloom.core.event.post;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 岗位与菜单关联信息变更事件
 */
public record PostMenuEvent(@NonNull BusinessType type, @NonNull Long postId, @NonNull Long menuId) {
}
