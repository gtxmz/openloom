package com.openloom.core.excel.write;

/**
 * 工作表级写后回调。
 * <p>调用时机：工作表创建、表头写入之前。用于设置列宽等整表属性。</p>
 */
public interface SheetWriteHook {
    /**
     * 工作表创建后回调。
     *
     * @param sheet 已创建的工作表
     */
    void afterSheetCreate(org.apache.poi.ss.usermodel.Sheet sheet);
}
