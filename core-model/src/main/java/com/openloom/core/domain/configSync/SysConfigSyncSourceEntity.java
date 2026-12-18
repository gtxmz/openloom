package com.openloom.core.domain.configSync;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.configSync.proxy.SysConfigSyncSourceEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 配置同步目标环境：测试区维护的「正式区」地址清单，同步时从此处选择要推送的目标环境。
 * <p>
 * 该表不参与同步，也不在正式区冻结清单内（自身是同步通道的配置，不是被同步的业务配置）。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_config_sync_source", comment = "配置同步目标环境表")
@EasyAlias("configSyncSource")
@EntityFileProxy
@FieldNameConstants
public class SysConfigSyncSourceEntity extends Entity implements ProxyEntityAvailable<SysConfigSyncSourceEntity, SysConfigSyncSourceEntityProxy> {
    /**
     * 环境名称（如「生产环境」，同步包 manifest 留痕使用）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "环境名称")
    private String name;
    /**
     * 环境访问地址（如 https://prod.example.com，末尾不含斜杠）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "环境访问地址")
    private String url;
    /**
     * 是否内网直连（true=允许非 HTTPS 地址，仅在私网/回环地址下可勾选）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否内网直连")
    private Boolean innerNet;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    /**
     * 备注
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "备注")
    private String remark;
}
