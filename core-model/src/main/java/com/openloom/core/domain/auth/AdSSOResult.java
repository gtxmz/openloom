package com.openloom.core.domain.auth;

import lombok.Data;

@Data
public class AdSSOResult {
    private Integer code;
    private String message;
    private AdSSOUserInfo data;
}
