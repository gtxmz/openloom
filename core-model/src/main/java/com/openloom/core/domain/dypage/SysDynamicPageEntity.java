package com.openloom.core.domain.dypage;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.TreeEntity;
import com.openloom.core.kernel.common.DesignerPlatform;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.dypage.proxy.SysDynamicPageEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dynamic_page", comment = "动态页面")
@TableIndex(name = "idx_dpage_name", fields = {"name"}, comment = "按页面名称检索")
@EasyAlias("dp")
@EntityFileProxy
public class SysDynamicPageEntity extends TreeEntity implements ProxyEntityAvailable<SysDynamicPageEntity , SysDynamicPageEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "平台（PC/MOBILE）")
    private DesignerPlatform platform;
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "动态页面配置")
    private String schema;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否为文件夹")
    private Boolean isDir;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用分享")
    private Boolean shareable;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否需要登录才能访问分享地址")
    private Boolean shareLoginRequired;
    /**
     * 当前生效版本号（0=从未发布）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "当前生效版本号（0=从未发布）")
    private Integer version;
    /**
     * 历史最大版本号（仅用于取号，不回退）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "历史最大版本号（仅用于取号，不回退）")
    private Integer maxVersion;
    /**
     * 未发布草稿配置
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "未发布草稿配置")
    private String draftSchema;
    /**
     * 草稿保存时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "草稿保存时间")
    private LocalDateTime draftUpdateTime;
}
