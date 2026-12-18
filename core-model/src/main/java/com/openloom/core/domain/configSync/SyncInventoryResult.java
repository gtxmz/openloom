package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 目标侧摘要结果：被请求对象的现状摘要 + 目标多出的对象清单。
 */
@Data
public class SyncInventoryResult {
    /**
     * 目标侧存在的对象摘要（请求中目标不存在的对象不出现在此列表）
     */
    private List<SyncInventoryItem> items = new ArrayList<>();
    /**
     * 目标多出的对象（源侧全量清单中不存在，同步时将删除）
     */
    private List<SyncExtraObject> extras = new ArrayList<>();
}
