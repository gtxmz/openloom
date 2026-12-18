package com.openloom.core.controller.menu;

import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.menu.MenuPlatform;
import com.openloom.core.domain.menu.MenuQuery;
import com.openloom.core.domain.menu.SysMenuDTO;
import com.openloom.core.service.menu.IMenuService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

@Controller
@Mapping("/menu")
@Post
@Valid
@XSlf4j
public class MenuController {
    @Inject
    private IMenuService menuService;

    /**
     * 新增或更新菜单
     *
     * @param dto 菜单
     * @return 操作结果
     */
    @Mapping("/addOrUpdate")
    @SuperAdmin
    @Log(module = "菜单管理", businessType = BusinessType.ADD_OR_UPDATE)
    public ApiResult addOrUpdate(@Validated SysMenuDTO dto) {
        menuService.addOrUpdate(dto.toEntity());
        return ApiResult.ok();
    }

    /**
     * 删除菜单
     *
     * @param id 菜单ID
     * @return 删除结果
     */
    @Mapping("/delete")
    @SuperAdmin
    @Log(module = "菜单管理", businessType = BusinessType.DELETE)
    public ApiResult delete(@NotNull(message = "id不能为空") Long id) {
        menuService.delete(id);
        return ApiResult.ok();
    }

    /**
     * 更改菜单状态
     *
     * @param id     菜单ID
     * @param enable 是否启用
     * @return 更改结果
     */
    @Mapping("/changeStatus")
    @SuperAdmin
    @Log(module = "菜单管理", businessType = BusinessType.UPDATE)
    public ApiResult changeStatus(@NotNull(message = "id不能为空") Long id, @NotNull(message = "是否启用不能为空") Boolean enable) {
        menuService.changeStatus(id, enable);
        return ApiResult.ok();
    }

    /**
     * 获取菜单树，用于菜单管理中的数据源
     *
     * @return 菜单树结构
     */
    @Mapping("/getTree")
    @AuthPerm(Perms.MENU_LIST)
    public Object getTree(MenuQuery query) {
        return menuService.getTree(query);
    }

    /**
     * 获取指定层级下现有菜单的最大排序值，用于新增菜单时给出排序默认值
     *
     * @param platform 平台
     * @param parentId 上级目录ID，为空表示顶级
     * @return 最大排序值
     */
    @Mapping("/getMaxSort")
    @SuperAdmin
    public Integer getMaxSort(MenuPlatform platform, Long parentId) {
        return menuService.getMaxSort(platform, parentId);
    }

    /**
     * 获取简单的菜单树，用于选择菜单
     */
    @Mapping("/getSimpleTree")
    public Object getSimpleTree(MenuPlatform platform) {
        return menuService.getSimpleTree(platform);
    }
}
