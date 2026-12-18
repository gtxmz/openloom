package com.openloom.core.domain.user;

import lombok.Data;

@Data
public class SysAdminDTO {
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
     * 密码
     */
    private String password;
    /**
     * 盐
     */
    private String salt;
}
