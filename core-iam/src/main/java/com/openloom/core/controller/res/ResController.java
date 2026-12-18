package com.openloom.core.controller.res;

import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.perm.PermOpType;
import com.openloom.core.domain.res.ResListQuery;
import com.openloom.core.domain.res.ResUserQuery;
import com.openloom.core.domain.res.SysResDTO;
import com.openloom.core.service.res.IResService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

@Controller
@Mapping("/res")
@Post
@Valid
public class ResController {
    @Inject
    private IResService resService;

    /**
     * 获取资源树（前端通用树形结构），用于展示或选择资源
     */
    @Mapping("/getSimpleTree")
    @AuthPerm(Perms.RES_LIST)
    public ApiResult getSimpleTree() {
        return ApiResult.ok(resService.getSimpleTree());
    }

    @Mapping("/getTree")
    @AuthPerm(Perms.RES_LIST)
    public ApiResult getTree(Long userId) {
        return ApiResult.ok(resService.getTree(userId));
    }

    @Mapping("/getList")
    @AuthPerm(Perms.RES_LIST)
    public ApiResult getList(ResListQuery query) {
        return ApiResult.ok(resService.getPageList(query));
    }

    /**
     * 查询指定用户的资源权限及其来源
     *
     * @param userId 用户ID
     */
    @Mapping("/getByUser")
    @AuthPerm(Perms.PERM_USER_RES)
    public ApiResult getByUser(@NotNull(message = "用户id不能为空") Long userId) {
        return ApiResult.ok(resService.getDTOListByUserId(userId));
    }

    /**
     * 查询被取消权限的资源ID列表
     *
     * @param userId 用户ID
     */
    @Mapping("/getDisabledByUser")
    @AuthPerm(Perms.PERM_USER_RES)
    public ApiResult getCanceledByUser(@NotNull(message = "用户id不能为空") Long userId) {
        return ApiResult.ok(resService.getDisabledByUser(userId));
    }

    @Mapping("/getUsersByRes")
    @AuthPerm(Perms.PERM_RES_USER)
    public ApiResult getUsersByRes(@NotNull(message = "请求参数不能为空") ResUserQuery query) {
        return ApiResult.ok(resService.getUsersByRes(query));
    }

    /**
     * 新增资源
     *
     * @param dto 资源数据
     */
    @Mapping("/addOrUpdate")
    @AuthPerm(Perms.RES_EDIT)
    @Log(module = "资源管理", businessType = BusinessType.ADD_OR_UPDATE)
    public ApiResult add(SysResDTO dto) {
        resService.addOrUpdate(dto);
        return ApiResult.ok();
    }

    /**
     * 删除资源
     *
     * @param ids 资源ID列表
     */
    @Mapping("/delete")
    @AuthPerm(Perms.RES_DELETE)
    @Log(module = "资源管理", businessType = BusinessType.DELETE)
    public ApiResult delete(List<Long> ids) {
        resService.delete(ids);
        return ApiResult.ok();
    }

    @Mapping("/changeGlobal")
    @AuthPerm(Perms.RES_EDIT)
    @Log(module = "资源管理", businessType = BusinessType.UPDATE)
    public ApiResult changeGlobal(@NotNull ResListQuery query) {
        resService.changeGlobal(query.getResId(), query.getGlobal());
        return ApiResult.ok();
    }

    @Mapping("/changeStatus")
    @AuthPerm(Perms.RES_EDIT)
    @Log(module = "资源管理", businessType = BusinessType.UPDATE)
    public ApiResult changeStatus(@NotNull(message = "id不能为空") Long id, @NotNull(message = "是否启用不能为空") Boolean enable) {
        resService.changeStatus(id, enable);
        return ApiResult.ok();
    }

    /**
     * 对用户与某个资源的权限进行操作（禁用、取消禁用、授权）
     *
     * @param userId     用户ID
     * @param resId      资源ID
     * @param type       操作类型
     * @param includeSub 是否包含子资源
     */
    @Mapping("/operate")
    @AuthPerm(Perms.PERM_RES_OPERATE)
    @Log(module = "权限资源", businessType = BusinessType.UPDATE)
    public ApiResult operate(Long userId, Long resId, PermOpType type, Boolean includeSub) {
        resService.operate(userId, resId, type, includeSub);
        return ApiResult.ok();
    }
}
