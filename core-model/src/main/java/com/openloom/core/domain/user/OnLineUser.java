package com.openloom.core.domain.user;

import com.openloom.core.kernel.security.LoginType;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class OnLineUser {
    /**
     * 会话编号（token的SHA-256前16位十六进制）：用于展示与踢人定位，不含token原文，不能作为登录凭据
     */
    private String token;
    private String name;
    private LoginType loginType;
    private LocalDateTime loginTime;
    private LocalDateTime lastOpTime;
    private Boolean online;
    private String ip;
    private Integer ttl;
    private String browser;
}
