package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 同步执行结果：配置整包事务落库的逐行结论。
 * <p>
 * 物理表 DDL 在配置事务提交后单独执行，失败不回滚已提交的配置，只把失败项写进 {@link #warnings}
 * 并把 {@link #success} 置 false。
 */
@Data
public class SyncApplyResult {
    /**
     * 是否执行成功（false 表示配置未写入，或配置已写入但物理表同步有失败项）
     */
    private boolean success;
    /**
     * 结果说明
     */
    private String message;
    /**
     * 逐行结论
     */
    private List<SyncPreviewItem> items = new ArrayList<>();
    /**
     * 提示信息
     */
    private List<String> warnings = new ArrayList<>();
    /**
     * 同步包清单（来源环境、发起人、包生成时间）：回传给发起端，两侧同步记录据此留痕来源侧信息
     */
    private SyncManifest manifest;
}
