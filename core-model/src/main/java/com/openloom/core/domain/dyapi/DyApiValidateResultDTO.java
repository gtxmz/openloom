package com.openloom.core.domain.dyapi;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 动态接口草稿校验结果（AI 生成场景使用：与保存草稿/发布同一套校验口径，只读校验、不落库、不影响运行时）
 */
@Data
public class DyApiValidateResultDTO {
    /**
     * 问题级别：错误（必须修复后才能应用/发布）
     */
    public static final String LEVEL_ERROR = "ERROR";
    /**
     * 问题级别：警告（建议修复，不阻断应用）
     */
    public static final String LEVEL_WARNING = "WARNING";
    /**
     * 问题级别：提示（补充说明，不阻断应用）
     */
    public static final String LEVEL_NOTE = "NOTE";

    /**
     * 是否校验通过（无 ERROR 级问题即为通过）
     */
    private boolean ok;
    /**
     * 接口类型（SCRIPT=Java脚本；TABLE=表绑定；SQL=手写SQL；空按 SCRIPT 处理）
     */
    private DyApiTypeEnum apiType;
    /**
     * 校验问题清单（按校验阶段顺序追加）
     */
    private List<Issue> issues = new ArrayList<>();
    /**
     * 表绑定类清洗后的启用字段清单（含强制补全的 id、剔除的系统维护列）；其他类型为 null
     */
    private List<DyApiField> responseFields;

    /**
     * 单条校验问题
     */
    @Data
    public static class Issue {
        /**
         * 问题级别（ERROR/WARNING/NOTE）
         */
        private String level;
        /**
         * 关联配置项（meta/name/path/methods/script/dsName/tableName/crudType/tenantColumn/responseFields/params/flow）
         */
        private String field;
        /**
         * 问题说明（面向用户展示）
         */
        private String message;
        /**
         * 关联节点ID（数据处理流类问题定位到具体节点；其它类型为空）
         */
        private String nodeId;
        /**
         * 问题分类（数据处理流类：PARSE/STRUCTURE/PROPERTY/VAR/EDGE_CONDITION/SUBFLOW/SCENE；其它类型为空）
         */
        private String code;

        /**
         * 无参构造（反序列化用）
         */
        public Issue() {
        }

        /**
         * 构造一条校验问题
         *
         * @param level   问题级别
         * @param field   关联配置项
         * @param message 问题说明
         */
        public Issue(String level, String field, String message) {
            this.level = level;
            this.field = field;
            this.message = message;
        }

        /**
         * 构造一条定位到节点的校验问题（数据处理流类）
         *
         * @param level   问题级别
         * @param field   关联配置项
         * @param message 问题说明
         * @param nodeId  关联节点ID
         * @param code    问题分类
         */
        public Issue(String level, String field, String message, String nodeId, String code) {
            this.level = level;
            this.field = field;
            this.message = message;
            this.nodeId = nodeId;
            this.code = code;
        }
    }
}
