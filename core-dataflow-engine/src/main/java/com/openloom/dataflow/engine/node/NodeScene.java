package com.openloom.dataflow.engine.node;

/**
 * 节点适用场景：数据处理流只有两种宿主——动态接口与定时任务，节点库按场景过滤。
 * <p>API 场景可含「接口输出」节点；TASK 场景禁止出现「接口输出」节点。</p>
 *
 * @since 0.0.1
 */
public enum NodeScene {
    /**
     * 动态接口（发布后对外提供 HTTP 接口，返回内容由「接口输出」节点定义）
     */
    API,
    /**
     * 定时任务（cron 触发执行，无返回内容）
     */
    TASK
}
