package com.openloom.core.domain.flow;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 业务数据变更明细JSON结构（sys_biz_data_change_log.diff 列）：fields=主表字段级diff，subs=子表明细整体diff
 */
@Data
public class BizDataChangeDiff {
    /**
     * 主表字段级变更列表（仅提交且发生实质变更的列）
     */
    private List<FieldDiff> fields;
    /**
     * 子表明细整体变更列表（不做行级拆分）
     */
    private List<SubDiff> subs;

    /**
     * 主表字段级变更条目
     */
    @Data
    public static class FieldDiff {
        /**
         * 字段key（列名）
         */
        private String fieldKey;
        /**
         * 字段名称（展示用）
         */
        private String fieldName;
        /**
         * 原值（统一字符串，空为null）
         */
        private String oldValue;
        /**
         * 新值（统一字符串，空为null）
         */
        private String newValue;
    }

    /**
     * 子表明细整体变更条目
     */
    @Data
    public static class SubDiff {
        /**
         * 子表模型code
         */
        private String subModelCode;
        /**
         * 子表名称（展示用）
         */
        private String subModelName;
        /**
         * 变更前明细行数组（已裁剪到子模型字段列）
         */
        private List<Map<String, Object>> oldValue;
        /**
         * 变更后明细行数组（已裁剪到子模型字段列）
         */
        private List<Map<String, Object>> newValue;
    }
}
