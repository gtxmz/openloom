package com.openloom.dataflow.engine;

import lombok.Data;

import java.util.Map;

/**
 * 定义中的连线：source 节点第 sourcePort 个输出 → target 节点第 targetPort 个输入。
 * <p>properties 承载边级配置：条件分支用 condition（SnEL 表达式）与 default（是否默认线），
 * conditionMode/conditionRule 仅供前端回显，执行只认 condition 与 default。</p>
 *
 * @since 0.0.1
 */
@Data
public class DfEdgeSpec {
    /**
     * 连线ID
     */
    private String id;
    /**
     * 上游节点ID
     */
    private String source;
    /**
     * 上游输出端口（从 0 起，空按 0）
     */
    private Integer sourcePort;
    /**
     * 下游节点ID
     */
    private String target;
    /**
     * 下游输入端口（从 0 起，空按 0；关联节点为 0/1）
     */
    private Integer targetPort;
    /**
     * 连线级配置（条件分支的 condition/default 等；旧定义缺省为 null）
     */
    private Map<String, Object> properties;

    /**
     * 上游输出端口（空按 0）
     *
     * @return 端口下标
     */
    public int sourcePortOrDefault() {
        return sourcePort == null ? 0 : sourcePort;
    }

    /**
     * 下游输入端口（空按 0）
     *
     * @return 端口下标
     */
    public int targetPortOrDefault() {
        return targetPort == null ? 0 : targetPort;
    }
}
