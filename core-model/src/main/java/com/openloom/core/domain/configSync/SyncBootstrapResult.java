package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 初始化清零结果：逐表清零行数与总量，页面据此提示「下一步执行全量同步」。
 */
@Data
public class SyncBootstrapResult {
    /**
     * 是否执行成功（失败时整包回滚，正式区数据保持不变）
     */
    private boolean success = true;
    /**
     * 结果说明
     */
    private String message;
    /**
     * 逐表清零结果
     */
    private List<SyncBootstrapItem> items = new ArrayList<>();
    /**
     * 清零行数合计
     */
    private long totalRows;

    /**
     * 追加单表清零结果并累加合计
     *
     * @param item 单表清零结果
     */
    public void addItem(SyncBootstrapItem item) {
        items.add(item);
        totalRows += item.getRows();
    }
}
