package com.openloom.core.domain.res;

import com.openloom.core.kernel.common.PageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class ResUserQuery extends PageInfo {
    private String account;
    private String name;
    private Boolean enable;
    private Long resId;
}
