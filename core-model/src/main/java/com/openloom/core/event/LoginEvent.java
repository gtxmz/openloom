package com.openloom.core.event;

import com.openloom.core.domain.security.LoginEventType;
import com.openloom.core.domain.security.LoginMethod;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * 用户登录相关事件
 */
public record LoginEvent(@NonNull Long compId, @Nullable LoginMethod method, @NonNull LoginEventType type,
                         @Nullable String account) {
}
