package com.openloom.core.domain.flow;

import lombok.Data;

/**
 * 子流程实例展示行（父实例表单页的子流程区块）
 */
@Data
public class FlowChildInstanceDTO {
    /**
     * 子流程实例ID
     */
    private Long instanceId;
    /**
     * 子流程标题（实例冗余）
     */
    private String title;
    /**
     * 子实例当前节点名称（逗号分隔；为空表示尚未到达节点）
     */
    private String nodeName;
    /**
     * 实例状态（见 FlowConst.STATE_*；中文展示由前端映射）
     */
    private String state;
}
