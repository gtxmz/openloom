package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 离线包导出入参：用户勾选的入口对象（为空表示全部导出）。
 * <p>
 * 离线包与在线同步使用同一份包结构，用于两侧网络不通时人工转运配置。
 */
@Data
public class SyncExportQuery {
    /**
     * 勾选的入口对象
     */
    private List<SyncItemRef> entries = new ArrayList<>();
}
