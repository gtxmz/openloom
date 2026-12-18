package com.openloom.core.controller.perm;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.domain.menu.MenuPlatform;
import com.openloom.core.domain.perm.BizPermQuery;
import com.openloom.core.domain.perm.PermExportType;
import com.openloom.core.domain.perm.PermOpType;
import com.openloom.core.domain.perm.PermUserQuery;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.perm.IPermExportService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

@Controller
@Mapping("/perm")
@Post
@Valid
@XSlf4j
public class PermController {
    @Inject
    private IPermService permService;
    @Inject
    private IPermExportService permExportService;
    @Inject
    private IFileService fileService;

    /**
     * 获取当前账号所具备的所有菜单及权限按钮列表
     *
     * @return 菜单及权限按钮列表
     */
    @Mapping("/getMenuPerms")
    public Object getMenuPerms(@NotNull(message = "平台不能为空") MenuPlatform platform) {
        var tokenInfo = AuthSupport.getTokenInfo();
        var loginType = tokenInfo.getLoginType();
        AssertUtils.notNull(loginType, "登录类型不能为空");
        if (platform.equals(MenuPlatform.PC)) {
            AssertUtils.isTrue(loginType.equals(LoginType.PC) || loginType.equals(LoginType.SIMULATE), "当前token登录类型不允许访问");
        } else {
            AssertUtils.isTrue(loginType.equals(LoginType.MOBILE) || loginType.equals(LoginType.SIMULATE), "当前token登录类型不允许访问");
        }
        return permService.getMenuPerms(platform);
    }

    /**
     * 查询指定用户的菜单权限（包括权限按钮）及其来源
     *
     * @param userId 用户ID
     */
    @Mapping("/getByUser")
    @AuthPerm(Perms.PERM_USER_MENU)
    public ApiResult getByUser(@NotNull(message = "用户id不能为空") Long userId) {
        return ApiResult.ok(permService.getMenuPermsByUser(userId));
    }

    /**
     * 查询被取消权限的菜单列表（包括按钮）
     *
     * @param userId 用户ID
     */
    @Mapping("/getDisabledByUser")
    @AuthPerm(Perms.PERM_USER_MENU)
    public ApiResult getCanceledByUser(@NotNull(message = "用户id不能为空") Long userId) {
        return ApiResult.ok(permService.getDisabledByUser(userId));
    }

    /**
     * 对用户与某个菜单的权限进行操作（禁用、取消禁用、授权）
     *
     * @param userId 用户ID
     * @param menuId 菜单ID
     * @param type   操作类型
     */
    @Mapping("/operate")
    @AuthPerm(Perms.PERM_MENU_OPERATE)
    @Log(module = "权限资源", businessType = BusinessType.UPDATE)
    public ApiResult operate(Long userId, Long menuId, PermOpType type) {
        permService.operate(userId, menuId, type);
        return ApiResult.ok();
    }

    /**
     * 查询具备指定菜单权限的用户
     *
     * @param query 筛选的参数
     * @return 用户列表（包含权限来源）
     */
    @Mapping("/getByMenu")
    @AuthPerm(Perms.PERM_MENU_USER)
    public ApiResult getByMenu(@Validated PermUserQuery query) {
        return ApiResult.ok(permService.getUsersByMenu(query));
    }

    /**
     * 人员→业务数据权限查询（行=用户×角色×业务，含来源链路）
     *
     * @param query 筛选的参数（userId 可选，account/name 模糊）
     * @return 业务权限行列表
     */
    @Mapping("/getBizPermByUser")
    @AuthPerm(Perms.PERM_USER_BIZ)
    public ApiResult getBizPermByUser(@Validated BizPermQuery query) {
        return ApiResult.ok(permService.getBizPermByUser(query));
    }

    /**
     * 业务→人员数据权限查询（行=业务×角色×用户，含来源链路）
     *
     * @param query 筛选的参数（businessId 必选，account/name 模糊）
     * @return 业务权限行列表
     */
    @Mapping("/getUsersByBizPerm")
    @AuthPerm(Perms.PERM_BIZ_USER)
    public ApiResult getUsersByBizPerm(@Validated BizPermQuery query) {
        return ApiResult.ok(permService.getUsersByBizPerm(query));
    }

    /**
     * 发起权限导出异步任务（全局同一时刻仅允许一个任务运行）
     *
     * @param types 导出类型列表（每个类型对应导出文件中的一个sheet）
     * @return 任务ID
     */
    @Mapping("/exportStart")
    @AuthPerm(Perms.PERM_EXPORT)
    public Long exportStart(@NotNull(message = "导出类型不能为空") List<PermExportType> types) {
        return permExportService.exportStart(types);
    }

    /**
     * 查询当前运行中的导出任务（全局唯一，可能由他人发起，持导出权限者均可见；每约2秒轮询一次即可）
     *
     * @return 任务快照（含状态/当前类型/已处理行数/发起人）；无运行任务返回 null
     */
    @Mapping("/exportCurrent")
    @AuthPerm(Perms.PERM_EXPORT)
    public ApiResult exportCurrent() {
        return ApiResult.ok(permExportService.exportCurrent());
    }

    /**
     * 分页查询导出历史（本租户记录，创建时间倒序）
     *
     * @param query 分页参数
     * @return 历史任务分页
     */
    @Mapping("/exportHistory")
    @AuthPerm(Perms.PERM_EXPORT)
    public ApiResult exportHistory(@Validated PageInfo query) {
        return ApiResult.ok(permExportService.exportHistory(query));
    }

    /**
     * 一键清空导出历史（仅终态记录：删除托管文件与任务行，运行中任务不受影响）
     */
    @Mapping("/exportClear")
    @Log(module = "权限导出", businessType = BusinessType.DELETE)
    @AuthPerm(Perms.PERM_EXPORT)
    public void exportClear() {
        permExportService.exportClear();
    }

    /**
     * 下载权限导出文件（导出完成后可用；GET 新窗口直下数据流，避免大文件驻留内存；文件由 IFileService 托管，经其流式回写响应）
     *
     * @param taskId 任务ID（query 传参，本租户内不限发起人）
     */
    @Mapping("/exportDownload")
    @Get
    @AuthPerm(Perms.PERM_EXPORT)
    public void exportDownload(@NotNull(message = "任务ID不能为空") Long taskId) {
        var task = permExportService.exportDownload(taskId);
        fileService.readToResponse(task.getFileId(), Context.current(), true);
    }
}
