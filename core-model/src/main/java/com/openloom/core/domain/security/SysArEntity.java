package com.openloom.core.domain.security;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.security.proxy.SysArEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 访问限制
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_access_restriction", comment = "访问限制策略表")
@EasyAlias("ar")
@EntityFileProxy
public class SysArEntity extends Entity implements ProxyEntityAvailable<SysArEntity, SysArEntityProxy> {
    /**
     * 起始IP
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 15, comment = "起始IP")
    private String startIp;
    /**
     * 结束IP
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 15, comment = "结束IP")
    private String endIp;
    /**
     * 是否有效，false则本条规则不会生效
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否有效，false则本条规则不会生效")
    private Boolean enable;
    /**
     * 有效期起
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "有效期起")
    private LocalDateTime startTime;
    /**
     * 有效期止
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "有效期止")
    private LocalDateTime endTime;
    /**
     * 策略类型
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "策略类型")
    private PolicyType type;
    /**
     * 排序
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序")
    private Integer sort;
    /**
     * 是否内置策略
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否内置策略")
    private Boolean buildIn;
    /**
     * 备注
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "备注")
    private String remark;

    public SysArDTO toDTO() {
        return BeanUtils.copyProperties(this, SysArDTO.class);
    }
}
