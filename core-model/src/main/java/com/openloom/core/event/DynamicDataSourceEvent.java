package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 动态数据源期望态变更事件：只带动作与数据源 ID，不带配置（配置含密码，订阅方一律回库读取后对账本地运行态）
 */
public record DynamicDataSourceEvent(
        @NonNull BusinessType type,
        @NonNull Long id
) {
}
