package com.openloom.core.domain.flow;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 流程内数据变更记录（流程表单页"数据变更"页签展示）
 */
@Data
public class FlowDataChangeDTO {
    /**
     * 记录ID
     */
    private Long id;
    /**
     * 变更人ID（系统动作为空）
     */
    private Long operatorId;
    /**
     * 变更人姓名（已回填，系统动作为"系统"）
     */
    private String operatorName;
    /**
     * 变更人IP
     */
    private String ip;
    /**
     * 变更时间
     */
    private LocalDateTime createTime;
    /**
     * 产生该变更的流程实例ID（直改等无实例来源为空）
     */
    private Long instanceId;
    /**
     * 流程实例标题（已回填；无实例来源为空）
     */
    private String instanceTitle;
    /**
     * 变更条目（主表字段级 + 子表明细整体）
     */
    private List<Item> items;

    /**
     * 变更条目：主表字段（kind=field）或子表明细整体（kind=sub）
     */
    @Data
    public static class Item {
        /**
         * 条目类型：field=主表字段 / sub=子表明细
         */
        private String kind;
        /**
         * 主表字段key（kind=field）/ 子表模型code（kind=sub）
         */
        private String fieldKey;
        /**
         * 字段名称 / 子表名称
         */
        private String fieldName;
        /**
         * 原值（kind=field 为字符串，kind=sub 为明细行数组）
         */
        private Object oldValue;
        /**
         * 新值（kind=field 为字符串，kind=sub 为明细行数组）
         */
        private Object newValue;
    }
}
