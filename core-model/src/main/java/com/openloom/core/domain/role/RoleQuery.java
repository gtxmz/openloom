package com.openloom.core.domain.role;

import com.openloom.core.kernel.common.Sort;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class RoleQuery extends Sort {
    private String code;
    private String name;
    private Boolean enable;
    private Boolean global;
}
