package com.openloom.core.event.dept;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 部门与资源关联信息变更事件
 */
public record DeptResEvent(@NonNull BusinessType type, @NonNull Long deptId, @NonNull Long resId) {
}
