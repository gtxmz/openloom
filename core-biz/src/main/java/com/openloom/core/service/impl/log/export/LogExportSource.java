package com.openloom.core.service.impl.log.export;

import java.util.Iterator;

/**
 * 日志导出数据源（本节点或远端节点）：统一提供节点总字节数与该节点时间有序事件迭代器。
 */
public interface LogExportSource extends AutoCloseable {
    /**
     * 节点ID
     *
     * @return 节点ID
     */
    String nodeId();

    /**
     * 建立数据源（远端节点在此刻拉流并解析响应头）
     */
    void open();

    /**
     * 节点候选文件解压后总字节估计
     *
     * @return 总字节数
     */
    long totalBytes();

    /**
     * 节点时间有序事件迭代器（open 后有效）
     *
     * @return 事件迭代器
     */
    Iterator<LogEvent> events();

    @Override
    default void close() {
    }
}
