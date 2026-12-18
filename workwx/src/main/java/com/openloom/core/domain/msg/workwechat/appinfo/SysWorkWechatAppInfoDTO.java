package com.openloom.core.domain.msg.workwechat.appinfo;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;

@Data
public class SysWorkWechatAppInfoDTO {
    private Long id;
    @NotBlank(message = "应用名称不能为空")
    private String name;
    @NotBlank(message = "企业id不能为空")
    private String corpId;
    @NotBlank(message = "应用id不能为空")
    private String agentId;
    //应用密钥：新增时必填（服务层校验）；编辑留空表示不修改
    private String corpSecret;
    @NotNull(message = "排序不能为空")
    private Integer sort;
    //推送消息用的token
    private String token;
    //推送消息用的token的过期时间
    private LocalDateTime expireTime;
    //是否是默认的应用，只能有一个
    @NotNull(message = "是否是默认应用不能为空")
    private Boolean fallback;

    public SysWorkWechatAppInfoEntity toEntity() {
        return BeanUtils.copyProperties(this, SysWorkWechatAppInfoEntity.class);
    }
}
