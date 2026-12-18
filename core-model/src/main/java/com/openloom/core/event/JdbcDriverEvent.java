package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;

/**
 * 自定义 JDBC 驱动运行时变更事件：唤醒其他节点关闭对应驱动的类加载器（数据库是唯一真相）
 */
public record JdbcDriverEvent(
        @NonNull BusinessType type,
        @NonNull Long id
) {
}
