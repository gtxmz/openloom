package com.openloom.core.event.dept;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 部门与菜单关联信息变更事件
 */
public record DeptMenuEvent(@NonNull BusinessType type, @NonNull Long deptId, @NonNull Long menuId) {
}
