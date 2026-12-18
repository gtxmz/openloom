package com.openloom.core.domain.user;

import com.easy.query.core.annotation.Column;
import lombok.Data;

@Data
public class SimpleUserInfo {
    private Long id;
    @Column("account")
    private String userName;
    private String name;
    private Long avatar;
    private String deptName;
    private String postName;
    /**
     * 是否公司/租户管理员（超管恒为true；手工填充不参与SQL投影）
     */
    private Boolean compAdmin;
    /**
     * 是否已绑定登录令牌（TOTP）（手工填充不参与SQL投影，不携带密钥）
     */
    private Boolean totpBound;
    /**
     * 登录时是否校验令牌动态码（未绑定时为空，手工填充不参与SQL投影）
     */
    private Boolean totpLoginEnabled;
    /**
     * 是否需强制修改密码（手工填充不参与SQL投影，来自当前会话快照）
     */
    private Boolean mustChangePwd;
}
