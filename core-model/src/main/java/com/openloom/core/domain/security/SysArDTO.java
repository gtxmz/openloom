package com.openloom.core.domain.security;

import com.openloom.common.utils.BeanUtils;
import com.openloom.core.annotation.valid.IP;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;

@Data
public class SysArDTO {
    private Long id;
    /**
     * 起始IP
     */
    @NotBlank(message = "起始IP不能为空")
    @IP
    private String startIp;
    /**
     * 结束IP
     */
    @NotBlank(message = "终止IP不能为空")
    @IP
    private String endIp;
    /**
     * 是否有效，false则本条规则不会生效
     */
    @NotNull(message = "是否有效不能为空")
    private Boolean enable;
    /**
     * 有效期起
     */
    private LocalDateTime startTime;
    /**
     * 有效期止
     */
    private LocalDateTime endTime;
    /**
     * 策略类型
     */
    @NotNull(message = "策略类型不能为空")
    private PolicyType type;
    /**
     * 排序
     */
    @NotNull(message = "排序不能为空")
    private Integer sort;
    /**
     * 是否内置策略
     */
    private Boolean buildIn;
    /**
     * 备注
     */
    @Length(max = 1000, message = "备注长度不能超过1000")
    private String remark;

    public SysArEntity toEntity() {
        return BeanUtils.copyProperties(this, SysArEntity.class);
    }
}
