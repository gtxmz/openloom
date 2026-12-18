package com.openloom.core.domain.user;

import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;

/**
 * 超管账号列表项
 * <p>
 * 仅下发展示所需字段，不含密码/盐/令牌密钥等敏感信息
 */
@Data
public class SysAdminListVO {
    /**
     * 账号ID
     */
    private Long id;
    /**
     * 账号
     */
    private String account;
    /**
     * 姓名
     */
    private String name;
    /**
     * 是否已绑定登录令牌（TOTP）
     * 手工填充不参与SQL投影，仅按密钥非空派生，密钥本身不下发
     */
    @ColumnIgnore
    private Boolean totpBound;
    /**
     * 登录时是否校验令牌动态码（绑定令牌后默认开启；未绑定时为空）
     */
    private Boolean totpLoginEnabled;
}
