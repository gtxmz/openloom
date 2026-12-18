package com.openloom.core.domain.dataflow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotEmpty;

import java.util.List;

/**
 * 「更新目标表」请求：按列定义创建目标表或补列（只 ADD COLUMN，不修改/删除既有列）。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowSyncColumnsDTO {
    /**
     * 数据源名称，可空（空=默认数据源）
     */
    private String dsName;
    /**
     * 目录名，可空（当前仅支持连接默认模式，必须留空）
     */
    private String catalog;
    /**
     * 模式名，可空（当前仅支持连接默认模式，必须留空）
     */
    private String schema;
    /**
     * 目标表名
     */
    @NotBlank(message = "目标表不能为空")
    private String table;
    /**
     * 表不存在时是否建表
     */
    private Boolean createIfAbsent;
    /**
     * 目标列定义
     */
    @NotEmpty(message = "列定义不能为空")
    private List<Column> columns;

    /**
     * 目标列定义项
     *
     * @since 0.0.1
     */
    @Data
    public static class Column {
        /**
         * 列名
         */
        @NotBlank(message = "列名不能为空")
        private String name;
        /**
         * 平台语义类型（DynamicColumnKind 名称，空或 AUTO 兜底字符串）
         */
        private String kind;
        /**
         * 长度或精度，可空
         */
        private Integer length;
        /**
         * 小数位，可空
         */
        private Integer scale;
        /**
         * 是否非空（补列时忽略，避免存量行校验失败）
         */
        private Boolean notNull;
        /**
         * 是否主键（仅建表时生效，补列时忽略）
         */
        private Boolean primaryKey;
        /**
         * 列注释，可空
         */
        private String comment;
    }
}
