package com.openloom.dataflow.engine.node;

import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 数据流节点处理器 SPI：框架内置节点与业务扩展节点实现同一接口，启动期由 {@link NodeRegistry} 统一收集。
 * <p>约束：</p>
 * <ul>
 *   <li>{@link #type()} 必须分段命名——内置节点 {@code builtin:xxx}，业务扩展 {@code biz:{模块}:{节点}}，撞名启动期拒绝</li>
 *   <li>扩展节点与内置节点同管线：同一 validate / dry-run / 物化预算 / 失败策略 / 样例落盘，无特殊通道</li>
 *   <li>接口只增方法（新能力以 default 提供），既有方法签名不再变更</li>
 * </ul>
 *
 * @since 0.0.1
 */
public interface NodeHandler {

    /**
     * 节点类型（唯一；builtin:* / biz:*）
     *
     * @return 类型编码
     */
    String type();

    /**
     * 显示名称
     *
     * @return 名称
     */
    default String displayName() {
        return type();
    }

    /**
     * 分组：read/process/script/flow/write/var/output（output=接口输出类，仅动态接口场景）
     *
     * @return 分组
     */
    default String group() {
        return "process";
    }

    /**
     * 节点说明
     *
     * @return 说明文本
     */
    default String description() {
        return "";
    }

    /**
     * 输入边数（0=源节点；2=双入边）
     *
     * @return 入边数
     */
    int inputArity();

    /**
     * 输出边数（0=汇聚节点）
     *
     * @return 出边数
     */
    int outputArity();

    /**
     * 是否汇聚节点（无输出）
     *
     * @return 无输出返回 true
     */
    default boolean sink() {
        return outputArity() == 0;
    }

    /**
     * 试运行时是否可产出样例数据
     *
     * @return 可产出返回 true
     */
    default boolean dryRunnable() {
        return true;
    }

    /**
     * 适用场景（缺省全部场景）；节点库按场景过滤，定义校验按场景约束
     *
     * @return 场景集合
     */
    default Set<NodeScene> scenes() {
        return Set.of(NodeScene.values());
    }

    /**
     * 是否支持节点预览（按配置取少量数据预览，设计器属性面板展示）
     *
     * @return 支持预览返回 true
     */
    default boolean previewable() {
        return false;
    }

    /**
     * 是否为内存型节点（需把整份上游数据读入内存才能计算，受物化预算约束；
     * 设计器据此展示「内存」标记，流式节点返回 false）
     *
     * @return 内存型返回 true
     */
    default boolean memResident() {
        return false;
    }

    /**
     * 输入锚点是否可复用（同一输入锚点允许多条入边；引擎把全部有效入边按顺序交给节点合并）。
     * <p>仅虚拟节点这类汇聚型节点声明；其它节点维持「入边数 == inputArity」的严格校验。</p>
     *
     * @return 可复用返回 true
     */
    default boolean reusableInputs() {
        return false;
    }

    /**
     * 输出锚点是否可复用（同一输出锚点允许多条出边；引擎按出边数自动广播数据）。
     * <p>仅分支、条件分支、虚拟节点等扇出型节点声明；其它节点维持「出边数 <= outputArity」的严格校验。</p>
     *
     * @return 可复用返回 true
     */
    default boolean reusableOutputs() {
        return false;
    }

    /**
     * 是否为纯装饰节点（备注说明等：不参与执行、不参与拓扑与入出边校验，且不允许连接任何连线）
     *
     * @return 装饰节点返回 true
     */
    default boolean decorative() {
        return false;
    }

    /**
     * 是否写节点（引擎对其按目标互斥执行，试运行转 dry-run）
     *
     * @return 写节点返回 true
     */
    default boolean write() {
        return "write".equals(group());
    }

    /**
     * 是否在进入 handle 前记录开始执行（默认 false）。
     * <p>仅「handle 内先完成自身工作（等待、外部发送等），随后原样透传上游数据」的节点声明：
     * 引擎在调用 handle 前请求开始执行并固定计时起点，使开始日志先于节点自身业务日志、
     * 耗时覆盖自身工作。流式/内存型节点不要声明，否则退回「一启动就记开始」。</p>
     *
     * @return handle 前开始返回 true
     */
    default boolean startsBeforeHandle() {
        return false;
    }

    /**
     * 写互斥键：同一键的写节点排队串行，不同键可并行执行。
     * <p>键代表写入目标（如「数据源 + 表」「协议 + 主机 + 端口」）。
     * 返回 null 表示写入目标尚未配置：静态串行推导跳过该节点，运行时按全局独占处理；
     * 返回空串表示目标已配置但含动态变量、无法静态确定，校验提示与所有写节点串行。</p>
     *
     * @param properties 节点配置
     * @return 互斥键；null=未配置，空串=目标无法静态确定
     */
    default String writeMutexKey(Map<String, Object> properties) {
        return null;
    }

    /**
     * 执行节点
     *
     * @param ctx    节点上下文（受控能力面）
     * @param inputs 入边数据集（按 targetPort 顺序；源节点为空列表）
     * @return 各输出端口的数据集（长度等于 {@link #outputArity()}；汇聚节点返回空数组）
     * @throws Exception 执行异常（引擎按失败策略处理并记录）
     */
    DataSet[] handle(NodeContext ctx, List<DataSet> inputs) throws Exception;

    /**
     * 保存/试运行前校验节点配置（缺项或不合法抛业务异常，message 直达界面）
     *
     * @param properties 节点配置
     */
    default void validate(Map<String, Object> properties) {
    }

    /**
     * 保存/试运行前校验节点配置（携带子流程嵌套信息）
     * <p>默认忽略嵌套信息转调 {@link #validate(Map)}；需要区分主图与循环容器内部流程的节点自行覆写。</p>
     *
     * @param properties 节点配置
     * @param nested     是否位于循环容器内部流程
     */
    default void validate(Map<String, Object> properties, boolean nested) {
        validate(properties);
    }

    /**
     * 属性表单项（前端属性面板 schema）
     *
     * @return 字段清单（不可为 null）
     */
    default List<PropertyField> propertySchema() {
        return List.of();
    }

    /**
     * 运行前预定义变量：引擎在拓扑调度之前统一注入变量通道，下游节点可直接按变量名引用，不要求连线。
     * <p>适用于常量/配置类节点；默认不定义变量。</p>
     *
     * @param properties 节点配置
     * @return 变量名 → 变量值（不可为 null）
     */
    default Map<String, Object> predefinedVars(Map<String, Object> properties) {
        return Map.of();
    }
}
