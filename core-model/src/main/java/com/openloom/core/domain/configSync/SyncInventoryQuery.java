package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 目标侧摘要查询：按源侧对象清单取目标侧的现状摘要（只算被请求的对象，避免全表传输）。
 */
@Data
public class SyncInventoryQuery {
    /**
     * 待查询的对象
     */
    private List<SyncItemRef> items = new ArrayList<>();
}
