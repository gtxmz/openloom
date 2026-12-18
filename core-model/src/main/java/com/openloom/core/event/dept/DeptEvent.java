package com.openloom.core.event.dept;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 部门信息变更事件
 */
public record DeptEvent(@NonNull BusinessType type, @NonNull Long deptId) {
}
