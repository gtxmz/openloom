package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 菜单信息变更事件
 */
public record MenuEvent(@NonNull BusinessType type, @NonNull Long menuId) {
}
