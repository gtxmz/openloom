package com.openloom.core.domain.perm;

public enum PermCopyType {
    FULL_OVERWRITE, // 完全覆盖模式
    INCREMENTAL_COPY // 增量复制模式（仅复制缺少的）
}
