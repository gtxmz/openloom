package com.openloom.core.service.menu;

import com.openloom.core.domain.menu.*;

import java.util.List;

public interface IMenuService {
    /**
     * 增加或更新菜单
     *
     * @param sysMenu 菜单实体对象
     */
    void addOrUpdate(SysMenuEntity sysMenu);

    /**
     * 删除菜单
     *
     * @param id 菜单iD
     */
    void delete(Long id);

    /**
     * 更改菜单状态
     *
     * @param id     菜单ID
     * @param enable 是否启用
     */
    void changeStatus(Long id, Boolean enable);

    /**
     * 查询菜单树
     *
     * @return 菜单树
     */
    List<SysMenuDTO> getTree(MenuQuery query);

    /**
     * 查询指定层级下现有菜单的最大排序值（新增菜单时用于给出排序默认值）
     *
     * @param platform 平台，为空则不限平台
     * @param parentId 上级目录ID，为空表示顶级
     * @return 最大排序值，该层级下无菜单时返回0
     */
    Integer getMaxSort(MenuPlatform platform, Long parentId);

    /**
     * 查询简单的菜单树，用于选择菜单
     *
     * @return 简单菜单树
     */
    List<SysSimpleMenuDTO> getSimpleTree(MenuPlatform platform);

    /**
     * 根据动态页面ID查询菜单（包含已停用的菜单）
     *
     * @param dyPageId 动态页面ID
     * @return 菜单
     */
    SysMenuDTO getMenuByDyPageId(Long dyPageId);

    /**
     * 存量菜单基线修正：把移动端「消息」菜单由动态页面占位改为原生页面组件（幂等，仅命中旧形态时生效）
     *
     * @return 影响行数
     */
    int upgradeLegacyMessageMenu();
}
