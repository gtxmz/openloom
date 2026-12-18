package com.openloom.core.domain.res;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;
/**
 * 资源管理页面前端提交的查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ResListQuery extends SortPageInfo {
    private Long resId;
    private String code;
    private String name;
    private Boolean global;
    private Boolean enable;
}
