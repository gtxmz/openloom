package com.openloom.core.domain.perm;

import com.openloom.core.kernel.common.PageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class PermUserQuery extends PageInfo {
    private Long menuId;
    private String account;
    private String name;
    private Boolean enable;
}
