package com.openloom.core.domain.api;

import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class ApiConfigQuery extends SortPageInfo {
    private String code;
    private String name;
    private String url;
    private HttpMethodEnum method;
}
