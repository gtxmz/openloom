package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 初始化清零的单表结果：记录清空的是哪张表、清掉了多少行，供页面与审计日志核对。
 */
@Data
public class SyncBootstrapItem {
    /**
     * 对象类型枚举名
     */
    private String kind;
    /**
     * 对象类型中文名
     */
    private String label;
    /**
     * 物理表名
     */
    private String table;
    /**
     * 是否为版本表
     */
    private boolean version;
    /**
     * 清零行数
     */
    private long rows;

    /**
     * 构造单表清零结果
     *
     * @param kind    对象类型
     * @param version 是否为版本表
     * @param table   物理表名
     * @param rows    清零行数
     * @return 单表清零结果
     */
    public static SyncBootstrapItem of(SyncObjectKind kind, boolean version, String table, long rows) {
        var item = new SyncBootstrapItem();
        item.setKind(kind.name());
        item.setLabel(kind.getLabel());
        item.setTable(table);
        item.setVersion(version);
        item.setRows(rows);
        return item;
    }
}
