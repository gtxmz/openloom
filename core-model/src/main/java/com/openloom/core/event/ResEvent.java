package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 资源信息变更事件
 */
public record ResEvent(@NonNull BusinessType type, @NonNull Long resId) {
}
