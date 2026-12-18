package com.openloom.core.domain.security;

import lombok.Data;
import lombok.experimental.FieldNameConstants;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Size;

import java.time.LocalDateTime;
import java.util.List;

@Data
@FieldNameConstants
public class SysTokenDTO {
    private Long id;
    private String token;
    @NotNull(message = "用户ID不能为空")
    private Long userId;
    private String user;
    @Size(max = 10, message = "允许的IP列表不能超过10个")
    private List<String> allowedIpList;
    private LocalDateTime overdueTime;
    @NotNull(message = "是否启用不能为空")
    private Boolean enable;
    private String remark;
    public SysTokenEntity toEntity() {
        SysTokenEntity entity = new SysTokenEntity();
        entity.setId(id);
        entity.setToken(token);
        entity.setUserId(userId);
        entity.setAllowedIpList(allowedIpList);
        entity.setOverdueTime(overdueTime);
        entity.setEnable(enable);
        entity.setRemark(remark);
        return entity;
    }
}
