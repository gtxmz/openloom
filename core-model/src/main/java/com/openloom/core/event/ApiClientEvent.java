package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * API 客户端配置变更事件：通知各节点清理本地缓存的 OkHttpClient，避免继续使用旧代理/超时/证书配置
 */
public record ApiClientEvent(
        @NonNull BusinessType type,
        Long id,
        List<Long> ids
) {
    public ApiClientEvent(@NonNull BusinessType type, Long id) {
        this(type, id, null);
    }

    public ApiClientEvent(@NonNull BusinessType type, List<Long> ids) {
        this(type, null, ids);
    }
}
