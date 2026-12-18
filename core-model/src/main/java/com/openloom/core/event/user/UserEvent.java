package com.openloom.core.event.user;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.user.SysUserEntity;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * 用户信息变更事件
 *
 * @param users 用户信息，id字段肯定有值，其他字段不一定，特别是只更新指定字段时，实体类只有更新的字段有值
 */
public record UserEvent(@NonNull BusinessType type, @NonNull List<SysUserEntity> users) {
}
