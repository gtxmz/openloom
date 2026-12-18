package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 同步对象引用：候选清单勾选与同步包组装的最小单位（对象类型 + 主键）。
 */
@Data
public class SyncItemRef {
    /**
     * 对象类型
     */
    private SyncObjectKind kind;
    /**
     * 对象主键 ID
     */
    private Long id;
}
