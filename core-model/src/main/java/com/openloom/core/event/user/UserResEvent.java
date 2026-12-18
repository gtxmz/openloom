package com.openloom.core.event.user;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.user.SysUserResEntity;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * 用户与资源关联信息变更事件
 */
public record UserResEvent(@NonNull BusinessType type, @NonNull List<SysUserResEntity> userResList) {
}
