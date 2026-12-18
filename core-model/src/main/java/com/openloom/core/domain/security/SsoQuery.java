package com.openloom.core.domain.security;

import lombok.Data;

@Data
public class SsoQuery {
    private String username;
    private String token;
    private Long compId;
}
