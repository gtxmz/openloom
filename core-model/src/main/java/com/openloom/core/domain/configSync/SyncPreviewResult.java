package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 同步预检结果：正式区对整包给出的逐行结论，存在阻断行时 {@code ok=false}。
 */
@Data
public class SyncPreviewResult {
    /**
     * 是否可执行（存在任一阻断行即 false）
     */
    private boolean ok = true;
    /**
     * 逐行结论
     */
    private List<SyncPreviewItem> items = new ArrayList<>();
    /**
     * 全局阻断原因（包结构非法、认证失败等非逐行问题）
     */
    private List<String> errors = new ArrayList<>();
    /**
     * 提示信息（不阻断，需人工关注）
     */
    private List<String> warnings = new ArrayList<>();

    /**
     * 追加一行结论，并按状态汇总是否可执行
     *
     * @param item 预检行结果
     */
    public void addItem(SyncPreviewItem item) {
        items.add(item);
        if (item.getStatus() != null && item.getStatus().isBlocking()) {
            ok = false;
        }
    }

    /**
     * 追加全局阻断原因
     *
     * @param error 阻断原因
     */
    public void addError(String error) {
        ok = false;
        errors.add(error);
    }
}
