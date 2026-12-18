package com.openloom.dataflow.spi;

/**
 * 数据流运行实例状态
 *
 * @since 0.0.1
 */
public enum DfRunStatusEnum {
    /**
     * 运行中
     */
    RUNNING,
    /**
     * 全部节点成功
     */
    SUCCESS,
    /**
     * 失败（含中止的节点）
     */
    FAILED,
    /**
     * 已取消
     */
    CANCELED,
    /**
     * 等待插件：无失败节点，但存在等待插件装载的节点（插件启用后重跑即可）
     */
    WAITING_PLUGIN
}
