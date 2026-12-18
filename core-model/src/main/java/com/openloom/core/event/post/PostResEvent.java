package com.openloom.core.event.post;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 岗位与资源关联信息变更事件
 */
public record PostResEvent(@NonNull BusinessType type, @NonNull Long postId, @NonNull Long resId) {
}
