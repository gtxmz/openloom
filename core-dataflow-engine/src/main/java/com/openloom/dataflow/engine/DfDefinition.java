package com.openloom.dataflow.engine;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 数据流定义（草稿/发布版本快照的 JSON 反序列化目标）：节点清单 + 连线清单 + 全局失败策略。
 *
 * @since 0.0.1
 */
@Data
public class DfDefinition {
    /**
     * 节点清单
     */
    private List<DfNodeSpec> nodes = new ArrayList<>();
    /**
     * 连线清单
     */
    private List<DfEdgeSpec> edges = new ArrayList<>();
    /**
     * 失败策略：ABORT=整体失败（默认）；SKIP=失败节点产出空集继续；SKIP_BRANCH=失败节点下游整支跳过
     */
    private String failurePolicy = "ABORT";
}
