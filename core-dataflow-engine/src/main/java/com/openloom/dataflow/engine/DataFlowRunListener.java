package com.openloom.dataflow.engine;

import java.util.List;
import java.util.Map;

/**
 * 数据流运行监听器：引擎在计划构建、节点开始/终态、连线走通、变量更新时回调，供运行监控落库与实时展示。
 * <p>线程模型：onNodeStart 在节点执行线程回调，且发生在该节点入边就绪之后（等待上游期间不回调）；
 * onNodeState 在节点执行线程收尾时回调；onEdgeActivated 在节点执行线程回调，实现方需自行保证线程安全。
 * 试运行与子流程不回调（事件统一归顶层运行实例）。</p>
 *
 * @since 0.0.1
 */
public interface DataFlowRunListener {

    /**
     * 执行计划就绪（拓扑分层，装饰节点已剔除）
     *
     * @param layers 拓扑分层节点（层内顺序未排序，按节点ID排序即引擎执行序号）
     */
    default void onPlan(List<List<DfNodeSpec>> layers) {
    }

    /**
     * 节点开始执行
     *
     * @param nodeId   节点ID
     * @param nodeName 节点显示名
     * @param nodeType 节点类型
     * @param seq      执行序号
     */
    default void onNodeStart(String nodeId, String nodeName, String nodeType, int seq) {
    }

    /**
     * 节点终态（成功/失败/跳过）
     *
     * @param state 节点运行状态
     */
    default void onNodeState(NodeRunState state) {
    }

    /**
     * 连线走通（产物已发布到该边；条件分支未选中与上游跳过不回调）
     *
     * @param edgeId 连线ID
     */
    default void onEdgeActivated(String edgeId) {
    }

    /**
     * 变量快照更新（节点终态后回调，实现方需自行截断/脱敏）
     *
     * @param vars 变量通道只读视图（回调期内可变，实现方需立即复制）
     */
    default void onVars(Map<String, Object> vars) {
    }

    /**
     * 节点运行日志（节点执行期调用，可能在节点消费流式数据的线程回调）
     *
     * @param nodeId   节点ID
     * @param nodeName 节点显示名
     * @param message  日志正文
     */
    default void onLog(String nodeId, String nodeName, String message) {
    }

    /**
     * 运行心跳（长节点执行期间由调度方周期回调，供监控页刷新心跳时间，避免误判"疑似中断"）
     */
    default void onHeartbeat() {
    }

    /**
     * 取消请求检查（调度循环按心跳周期回调）：实现方从持久化状态读取外部（含其它节点）发起的取消
     *
     * @return 已请求取消返回 true
     */
    default boolean cancelRequested() {
        return false;
    }

    /**
     * 运行级日志（无节点归属，如运行超时/外部取消收口），由监听器落库
     *
     * @param message 日志正文
     */
    default void onRunLog(String message) {
    }
}
