package com.openloom.core.kernel.common;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.jspecify.annotations.Nullable;
import com.openloom.common.annotation.JsonField;

@EqualsAndHashCode(callSuper = true)
@Data
public class SortPageInfo extends PageInfo{
    //排序条件，可能为null
    @JsonField(encode = false)
    @Nullable
    private TableSort sortParam;
}
