package com.openloom.core.event.user;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.user.SysUserPostEntity;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * 用户与岗位关联信息变更事件
 */
public record UserPostEvent(@NonNull BusinessType type, @NonNull List<SysUserPostEntity> userPostList) {
}
