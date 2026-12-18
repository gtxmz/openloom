package com.openloom.core.domain.user;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 新增超管账号请求参数
 */
@Data
public class AdminAddDTO {
    /**
     * 账号
     */
    @NotBlank(message = "账号不能为空")
    @Length(max = 20, message = "账号长度不能超过20")
    private String account;
    /**
     * 姓名
     */
    @NotBlank(message = "姓名不能为空")
    @Length(max = 30, message = "姓名长度不能超过30")
    private String name;
    /**
     * 操作者本人的令牌动态码（6位）
     */
    @NotBlank(message = "动态码不能为空")
    private String totpCode;
}
