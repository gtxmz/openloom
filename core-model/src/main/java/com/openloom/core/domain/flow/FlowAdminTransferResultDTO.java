package com.openloom.core.domain.flow;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 管理员批量转办结果（成功数 + 失败明细）
 */
@Data
public class FlowAdminTransferResultDTO {
    /**
     * 成功条数
     */
    private int successCount;
    /**
     * 失败条数
     */
    private int failCount;
    /**
     * 失败明细（逐条任务）
     */
    private List<Fail> fails = new ArrayList<>();

    /**
     * 单条转办失败明细
     */
    @Data
    public static class Fail {
        /**
         * 任务ID
         */
        private Long taskId;
        /**
         * 流程实例ID
         */
        private Long instanceId;
        /**
         * 流程标题
         */
        private String instanceTitle;
        /**
         * 节点名称
         */
        private String nodeName;
        /**
         * 原办理人姓名
         */
        private String assigneeName;
        /**
         * 失败原因
         */
        private String reason;
    }
}
