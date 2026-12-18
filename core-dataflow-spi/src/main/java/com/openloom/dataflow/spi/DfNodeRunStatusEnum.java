package com.openloom.dataflow.spi;

/**
 * 数据流节点级运行状态
 *
 * @since 0.0.1
 */
public enum DfNodeRunStatusEnum {
    /**
     * 待执行
     */
    PENDING,
    /**
     * 执行中
     */
    RUNNING,
    /**
     * 成功
     */
    SUCCESS,
    /**
     * 失败
     */
    FAILED,
    /**
     * 按失败策略跳过
     */
    SKIPPED,
    /**
     * 等待插件：节点类型由插件提供但本节点未装载（插件未启用或尚未预铺），运行暂停待恢复
     */
    WAITING_PLUGIN
}
