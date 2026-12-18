package com.openloom.core.domain.user;

import lombok.Data;
import lombok.experimental.FieldNameConstants;

@Data
@FieldNameConstants
public class LiteUserInfo {
    private Long id;
    private String account;
    private String name;
    private Boolean deleted;
}
