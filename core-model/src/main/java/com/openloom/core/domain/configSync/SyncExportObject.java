package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 导出同步包的对象构成：按对象类型汇总的行数，用于同步记录的明细留痕。
 */
@Data
public class SyncExportObject {
    /**
     * 对象类型枚举名
     */
    private String kind;
    /**
     * 对象类型中文名
     */
    private String label;
    /**
     * 包内该类型的主表行数
     */
    private int count;

    /**
     * 构造导出对象构成
     *
     * @param kind  对象类型
     * @param count 主表行数
     * @return 对象构成
     */
    public static SyncExportObject of(SyncObjectKind kind, int count) {
        var object = new SyncExportObject();
        object.setKind(kind.name());
        object.setLabel(kind.getLabel());
        object.setCount(count);
        return object;
    }
}
