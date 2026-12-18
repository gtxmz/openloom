package com.openloom.core.domain.dydatasource;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 自定义 JDBC 驱动元信息修改（不支持替换文件）
 */
@Data
public class JdbcDriverUpdateDTO {
    @NotNull(message = "驱动ID不能为空")
    private Long id;
    @NotBlank(message = "驱动名称不能为空")
    @Length(max = 100, message = "驱动名称长度不能超过100")
    private String name;
    @Length(max = 500, message = "备注长度不能超过500")
    private String remark;
    @NotBlank(message = "驱动类名不能为空")
    @Length(max = 200, message = "驱动类名长度不能超过200")
    private String driverClassName;
    /**
     * 启用状态（为空表示不修改）
     */
    private Boolean enable;
}
