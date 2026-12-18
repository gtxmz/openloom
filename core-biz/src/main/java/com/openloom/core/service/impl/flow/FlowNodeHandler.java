package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.flow.definition.NodeRefsProvider;

import java.util.List;

/**
 * 工作流节点处理器 SPI：一种节点 = 一个实现类，由 {@link FlowNodeRegistry} 启动期收集。
 * <p>内置节点类型沿用裸值（start/manual/...），业务扩展必须使用 {@code biz:{模块}:{节点}} 前缀。
 * 引擎只做注册表查找与上下文构造，节点行为全部由实现类承接，新增节点不需要修改引擎。</p>
 * <p>继承 {@link NodeRefsProvider}：注册表同时是「模型字段引用」扫描的提供者表。</p>
 */
public interface FlowNodeHandler extends NodeRefsProvider {
    /**
     * 节点类型（内置裸值或 biz:{模块}:{节点}）
     *
     * @return 类型
     */
    String type();

    /**
     * 展示名称
     *
     * @return 名称
     */
    String displayName();

    /**
     * 分组
     *
     * @return 分组
     */
    String group();

    /**
     * 属性 schema（可为空清单，不允许 null）
     *
     * @return 属性元数据清单
     */
    default List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of();
    }

    /**
     * 令牌到达节点时的推进动作（必须实现）
     *
     * @param ctx 节点执行上下文
     */
    void advance(FlowNodeContext ctx);

    /**
     * 提交前模拟探测（默认停止探测）
     *
     * @param ctx 探测上下文
     */
    default void probe(FlowProbeContext ctx) {
        //不可预测处不探测
    }

    /**
     * 节点可编辑字段白名单（默认无，返回 null 表示节点不参与表单保存）
     *
     * @param node 节点定义
     * @return 字段键列表或 null
     */
    default List<String> editableFields(FlowNode node) {
        return null;
    }

    /**
     * 节点字段权限配置（默认无）
     *
     * @param node 节点定义
     * @return 字段权限配置或 null
     */
    default FlowNodeProps.FieldPerm fieldPerm(FlowNode node) {
        return null;
    }

    /**
     * 人工节点属性（仅人工节点返回非 null，供办理操作读取权限/完成条件等配置）
     *
     * @param node 节点定义
     * @return 人工节点属性或 null
     */
    default FlowNodeProps.Manual manualProps(FlowNode node) {
        return null;
    }

    /**
     * 是否开始节点
     *
     * @return true=开始节点
     */
    default boolean startNode() {
        return false;
    }

    /**
     * 是否人工节点
     *
     * @return true=人工节点
     */
    default boolean manualNode() {
        return false;
    }

    /**
     * 是否支持表单编辑（开始/人工节点，退回目标与上一节点判定共用）
     *
     * @return true=表单可编辑节点
     */
    default boolean formEditable() {
        return false;
    }
}
