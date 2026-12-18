package com.openloom.core.event.post;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 岗位信息变更事件
 */
public record PostEvent(@NonNull BusinessType type, @NonNull Long postId) {
}
