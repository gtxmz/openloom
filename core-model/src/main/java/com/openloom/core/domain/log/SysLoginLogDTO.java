package com.openloom.core.domain.log;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.core.domain.security.LoginEventType;
import com.openloom.core.domain.security.LoginMethod;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import com.openloom.common.annotation.JsonField;

import java.time.LocalDateTime;

@Data
@FieldNameConstants
public class SysLoginLogDTO {
    private Long id;
    private Long userId;
    @ColumnIgnore
    private String userName;
    private String ip;
    private String browser;
    private LoginMethod loginMethod;
    private LoginEventType loginEvent;
    @JsonField(format = "yyyy-MM-dd HH:mm:ss.SSS")
    private LocalDateTime time;
    private String addr;
}
