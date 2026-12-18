package com.openloom.core.domain.log;

import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import com.openloom.common.annotation.JsonField;

import java.time.LocalDateTime;

@Data
@FieldNameConstants
public class SysErrorLogDTO {
    private Long id;
    private String stackTrace;
    @JsonField(format = "yyyy-MM-dd HH:mm:ss.SSS")
    private LocalDateTime createTime;
    private Long traceId;
    private Long userId;
    @ColumnIgnore
    private String user;
    private Long compId;
}
