package com.openloom.core.kernel.common;

import lombok.Data;
import com.openloom.common.annotation.JsonField;

@Data
public class Sort {
    //排序条件，可能为null
    @JsonField(encode = false)
    private TableSort sortParam;
}
