package com.openloom.core.domain.bizDesign;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 从已有数据库表导入数据模型请求（仅登记元数据，不执行任何 DDL；导入后需「同步到数据库」补齐平台必需列）
 */
@Data
public class DataModelImportDTO {
    @NotNull(message = "所属业务ID不能为空")
    private Long businessId;
    @NotBlank(message = "物理表名不能为空")
    @Length(max = 50, message = "物理表名长度不能超过50个字符")
    private String tableName;
    @NotBlank(message = "模型名称不能为空")
    @Length(max = 50, message = "模型名称长度不能超过50个字符")
    private String modelName;
    @NotBlank(message = "模型类型不能为空")
    @Length(max = 10, message = "模型类型长度不能超过10个字符")
    private String modelType;
    /**
     * 关联的主表模型ID（modelType 为 sub 时必填）
     */
    private Long mainModelId;
    @Length(max = 20, message = "关联关系长度不能超过20个字符")
    private String relation;
    @Length(max = 500, message = "描述长度不能超过500个字符")
    private String description;
}
