package com.openloom.core.domain.menu;

import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

/**
 * 匹配前端路由的菜单结构
 */
@Data
public class SysMenuRouterDTO {
    /**
     * 路由路径
     */
    private String path;
    /**
     * 路由名称
     */
    private String name;
    /**
     * 菜单类型
     */
    @NotNull(message = "菜单类型不能为空")
    private MenuType type;
    /**
     * 组件路径，仅外链时可为空
     */
    private String component;
    /**
     * 路由重定向地址
     */
    private String redirect;
    /**
     * 菜单排序
     */
    @NotNull(message = "菜单类型不能为空")
    private Integer sort;
    /**
     * 菜单元数据
     */
    private MetaVo meta;
    /**
     * 子菜单，非数据库字段
     */
    @TreeChildrenList
    private List<SysMenuRouterDTO> children;
    @TreeId
    private Long id;
    @TreeParentId
    private Long parentId;
    /**
     * 权限标识
     */
    private String perms;
    /**
     * 是否系统菜单（系统菜单仅管理员可见）
     */
    private Boolean isSystem;
    /**
     * 是否全局的（所有人都具备）
     */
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
     * 权限来源，非数据库字段
     */
    private List<String> allSource;

    public SysMenuEntity toEntity() {
        //id,createTime,createBy等字段会由EasyQueryInterceptor自动填充（仅限继承BaseEntity的实体类）
        name = path;
        SysMenuEntity entity = new SysMenuEntity();
        BeanUtils.copyProperties(this, entity, true);
        if (meta != null) {
            entity.setTitle(meta.getTitle());
            entity.setUrl(meta.getUrl());
            entity.setIsHide(meta.getIsHide());
            entity.setIsKeepAlive(meta.getIsKeepAlive());
            entity.setIsFull(meta.getIsFull());
            entity.setIsAffix(meta.getIsAffix());
            entity.setIsIframe(meta.getIsIframe());
            entity.setIcon(meta.getIcon());
            entity.setDynamicPageId(meta.getDynamicPageId());
        }
        return entity;
    }
}
