package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * 系统配置变更事件
 */
public record ConfigEvent(@NonNull BusinessType type, @NonNull String key, @Nullable String value) {
}
