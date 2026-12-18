package com.openloom.core.kernel.common;

import com.easy.query.core.api.dynamic.sort.ObjectSort;
import com.easy.query.core.api.dynamic.sort.ObjectSortBuilder;
import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

@Data
public class TableSort implements ObjectSort {
    @NotBlank(message = "排序字段不能为空")
    private String prop;
    @NotNull(message = "排序方式不能为空")
    private boolean asc;
    @Override
    public void configure(ObjectSortBuilder builder) {
        builder.orderBy(prop,asc);
    }
}
