package com.openloom.core.domain.menu;

import com.easy.query.core.annotation.ColumnIgnore;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.kernel.base.TreeEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.menu.proxy.SysMenuEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;

/**
 * 菜单表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_menu", comment = "菜单表")
@TableIndex(name = "idx_menu_path", fields = {"path"}, comment = "按路由路径定位菜单")
@TableIndex(name = "idx_menu_platform_parent", fields = {"platform", "parentId"}, comment = "按平台+父菜单加载菜单树")
@TableIndex(name = "idx_menu_dyn_page", fields = {"dynamicPageId"}, comment = "按动态页面反查菜单")
@EasyAlias("menu")
@EntityFileProxy
public class SysMenuEntity extends TreeEntity implements ProxyEntityAvailable<SysMenuEntity, SysMenuEntityProxy> {
    /**
     * 菜单类型
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "菜单类型")
    private MenuType type;
    /**
     * 平台（PC/MOBILE）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "平台（PC/MOBILE）")
    private MenuPlatform platform;
    /**
     * 菜单标题
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "菜单标题")
    private String title;
    /**
     * 路由路径
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "路由路径")
    private String path;
    /**
     * 路由重定向
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "路由重定向")
    private String redirect;
    /**
     * 菜单图标
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "菜单图标")
    private String icon;
    /**
     * 组件路径
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "组件路径")
    private String component;
    /**
     * 动态页面id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "动态页面id")
    private Long dynamicPageId;
    /**
     * 链接地址
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "链接地址")
    private String url;
    /**
     * 帆软报表地址
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "帆软报表地址")
    private String reportUrl;
    /**
     * 权限标识
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "权限标识")
    private String perms;
    /**
     * 是否隐藏（0不隐藏1隐藏）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否隐藏（0不隐藏1隐藏）")
    private Boolean isHide;
    /**
     * 是否缓存（0不缓存1缓存）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否缓存（0不缓存1缓存）")
    private Boolean isKeepAlive;
    /**
     * 是否固定（0不固定1固定）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否固定（0不固定1固定）")
    private Boolean isAffix;
    /**
     * 是否全屏显示（0否1是）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否全屏显示（0否1是）")
    private Boolean isFull;
    /**
     * 是否内嵌显示（0否1是）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否内嵌显示（0否1是）")
    private Boolean isIframe;
    /**
     * 是否系统菜单（系统菜单仅超级管理员可见）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否系统菜单（系统菜单仅超级管理员可见）")
    private Boolean isSystem;
    /**
     * 是否显示用户信息水印
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否显示用户信息水印")
    private Boolean showUserInfo;
    /**
     * 是否全局的（所有人都具备）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否全局的（所有人都具备）")
    private Boolean global;
    /**
     * 备注
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "备注")
    private String remark;
    /**
     * 所属插件ID（插件登记的菜单；卸载时用于精确检查授权引用）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "所属插件ID")
    private String pluginId;
    @ColumnIgnore
    private String sourceName;
    /**
     * 该菜单的权限来源（非数据库字段）
     */
    @ColumnIgnore
    private List<String> allSource;

    public SysMenuRouterDTO toMenuRouterDTO() {
        SysMenuRouterDTO dto = new SysMenuRouterDTO();
        dto.setMeta(new MetaVo());
        //复制同名字段的值
        BeanUtils.copyProperties(this, dto, true);
        BeanUtils.copyProperties(this, dto.getMeta(), true);
        if (dto.getAllSource() != null) {//如果from不为空，复制后的vo的from字段是只读的List，无法新增，故而用ArrayList包一下
            dto.setAllSource(new ArrayList<>(dto.getAllSource()));
        } else {
            dto.setAllSource(new ArrayList<>());
        }
        return dto;
    }
}
