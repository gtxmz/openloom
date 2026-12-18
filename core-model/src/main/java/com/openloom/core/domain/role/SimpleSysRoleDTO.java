package com.openloom.core.domain.role;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

@Data
public class SimpleSysRoleDTO {
    /**
     * 角色ID
     */
    private Long id;
    /**
     * 角色编码
     */
    @NotBlank(message = "角色编码不能为空")
    @Length(max = 20, message = "角色编码不能超过20个字符")
    private String code;
    /**
     * 角色名称
     */
    @NotBlank(message = "角色名称不能为空")
    @Length(max = 255, message = "角色名称不能超过255个字符")
    private String name;
    /**
     * 是否全局的（即所有人都有这个角色）
     */
    @NotNull(message = "`是否全局`不能为空")
    private Boolean global;
}
