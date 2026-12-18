package com.openloom.core.domain.res;

import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import com.openloom.common.annotation.JsonField;

import java.util.List;

@Data
@FieldNameConstants
public class ResUser {
    private Long id;
    private String account;
    private String name;
    @JsonField(encode = false)
    private String sourceName;
    @JsonField(encode = false)
    private Long resId;
    @ColumnIgnore
    private List<String> allSource;//权限来源
    private Boolean enable;
}
