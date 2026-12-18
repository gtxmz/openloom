package com.openloom.core.domain.menu;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import com.openloom.common.domain.ITreeEntity;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.StringUtils;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.ArrayList;
import java.util.List;

@Data
@FieldNameConstants
public class SysMenuDTO implements ITreeEntity {
    @TreeId
    private Long id;
    /**
     * 菜单类型
     */
    @NotNull(message = "类型不能为空")
    private MenuType type;
    /**
     * 平台（PC/MOBILE）
     */
    @NotNull(message = "平台不能为空")
    private MenuPlatform platform;
    /**
     * 菜单标题
     */
    @NotBlank(message = "菜单名称不能为空")
    @Length(max = 255, message = "菜单名称长度不能超过255个字符")
    private String title;
    /**
     * 路由路径
     */
    @Length(max = 255, message = "路由路径长度不能超过255个字符")
    private String path;
    /**
     * 路由重定向
     */
    @Length(max = 255, message = "路由重定向长度不能超过255个字符")
    private String redirect;
    /**
     * 菜单图标
     */
    @Length(max = 100, message = "菜单图标长度不能超过100个字符")
    private String icon;
    /**
     * 组件路径
     */
    @Length(max = 255, message = "组件路径长度不能超过255个字符")
    private String component;
    /**
     * 动态页面ID
     */
    private Long dynamicPageId;
    /**
     * 链接地址
     */
    private String url;
    /**
     * 帆软报表链接地址
     */
    private String reportUrl;
    /**
     * 权限标识
     */
    @Length(max = 100, message = "权限标识长度不能超过100个字符")
    private String perms;
    /**
     * 是否隐藏（0不隐藏1隐藏）
     */
    @NotNull(message = "是否隐藏不能为空")
    private Boolean isHide;
    /**
     * 是否缓存（0不缓存1缓存）
     */
    @NotNull(message = "是否缓存不能为空")
    private Boolean isKeepAlive;
    /**
     * 是否固定（0不固定1固定）
     */
    @NotNull(message = "是否固定不能为空")
    private Boolean isAffix;
    /**
     * 是否全屏显示（0否1是）
     */
    @NotNull(message = "是否全屏不能为空")
    private Boolean isFull;
    /**
     * 是否内嵌显示（0否1是）
     */
    @NotNull(message = "是否iframe不能为空")
    private Boolean isIframe;
    /**
     * 是否系统菜单（系统菜单仅超级管理员可见）
     */
    @NotNull(message = "是否系统菜单不能为空")
    private Boolean isSystem;
    /**
     * 是否显示用户信息水印
     */
    private Boolean showUserInfo;
    /**
     * 是否全局的（所有人都具备）
     */
    @NotNull(message = "是否全局菜单不能为空")
    private Boolean global;
    /**
     * 备注
     */
    private String remark;
    /**
     * 是否启用
     */
    private Boolean enable;
    /**
     * 当前查询的菜单的来源
     */
    private String source;
    /**
     * 该菜单的权限总的来源
     */
    private List<String> allSource;
    /**
     * 名称
     */
    @Length(max = 255, message = "名称长度不能超过255个字符")
    private String name;
    /**
     * 上级ID
     */
    @TreeParentId
    private Long parentId;
    @ColumnIgnore
    @TreeChildrenList
    private List<SysMenuDTO> children;
    /**
     * 排序
     */
    @NotNull(message = "排序不能为空")
    private Integer sort;
    /**
     * 祖级列表
     */
    @Length(max = 210, message = "祖级列表长度不能超过210个字符")
    private String ancestors;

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

    public SysMenuEntity toEntity() {
        var entity = BeanUtils.copyProperties(this, SysMenuEntity.class);
        // 按钮没有路由地址，name 列 NOT NULL，需回退为标题（与存量数据口径一致）
        entity.setName(StringUtils.isNotEmpty(path) ? path : title);
        return entity;
    }
}
