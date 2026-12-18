package com.openloom.core.domain.dyapi;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.Encryption;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.dyapi.proxy.SysDynamicApiVersionEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 动态API版本表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dynamic_api_version", comment = "动态API版本表")
@TableIndex(name = "uk_dav_api_version", fields = {"apiId", "version"}, unique = true, comment = "同接口下版本号唯一")
@TableIndex(name = "idx_dav_api", fields = {"apiId"}, comment = "按动态API检索版本历史")
@EasyAlias("dav")
@EntityFileProxy
@FieldNameConstants
public class SysDynamicApiVersionEntity extends Entity implements ProxyEntityAvailable<SysDynamicApiVersionEntity, SysDynamicApiVersionEntityProxy> {
    /**
     * 所属动态API ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属动态API ID")
    private Long apiId;
    /**
     * 版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号")
    private Integer version;
    /**
     * 该版本的设计定义快照（JSON，含脚本，整列加密）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本的设计定义快照（JSON，含脚本）")
    private String definition;
}
