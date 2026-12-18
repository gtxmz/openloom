package com.openloom.core.domain.dept;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class DepListQuery extends SortPageInfo {
    private Long deptId;
    private String code;
    private String name;
    private DeptType type;
    private Boolean enable;
}
