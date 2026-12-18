package com.openloom.core.controller.user;

import com.easy.query.core.basic.jdbc.tx.Transaction;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.RsaUtils;
import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.Admin;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.user.Gender;
import com.openloom.core.domain.user.SysUserDTO;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.UserListQuery;
import com.openloom.core.domain.user.UserPageListQuery;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.auth.ITotpService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.excel.ExcelUtils;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;
import org.noear.solon.web.sse.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

@XSlf4j
@Controller
@Mapping("/user")
@Post
@Valid
public class UserController {
    @Inject
    private IUserService userService;
    @Inject
    private ITotpService totpService;
    @Inject
    private IFileService fileService;

    /**
     * 获取当前登录的用户信息
     */
    @Mapping("/info")
    public ApiResult getUserInfo() {
        return ApiResult.ok(userService.getUserInfo(AuthSupport.getLoginIdNotNull()));
    }

    /**
     * 根据参数筛选并分页查询用户信息
     *
     * @param query 筛选的参数
     */
    @Mapping("/list")
    @AuthPerm(Perms.USER_LIST)
    @Get
    public ApiResult getUserList(@Validated UserPageListQuery query) {
        return ApiResult.ok(userService.getPageList(query, null));
    }

    /**
     * 根据参数筛选并分页查询用户信息
     *
     * @param query 筛选的参数
     */
    @Mapping("/simplePageList")
    @Get
    public ApiResult getSimpleUserPageList(@Validated UserPageListQuery query) {
        return ApiResult.ok(userService.getSimplePageList(query));
    }

    @Mapping("/simpleList")
    @Get
    public ApiResult getSimpleUserList(@Validated UserListQuery query) {
        return ApiResult.ok(userService.getSimpleList(query));
    }

    /**
     * 本接口当前主要是前端的人员选择器用，如果增加@AuthPerm(Perms.USER_LIST)会导致没有权限的人没法选人
     * 所以暂定本接口只要是登录的用户都能查询，因为返回的字段内容有限，可以接受
     */
    @Mapping("/listByIds")
    public Object listByIds(List<Long> ids, Long compId) {
        return userService.getByIds(ids, compId);
    }

    /**
     * 按账号批量查询用户简要信息（人员选择器按账号回显用）。
     * <p>与 listByIds 同口径：只要是登录用户即可查询，返回字段有限，账号匹配忽略大小写。</p>
     *
     * @param accounts 账号列表
     * @param compId   公司/租户ID，为空时取当前登录者所属租户
     */
    @Mapping("/listByAccounts")
    public Object listByAccounts(List<String> accounts, Long compId) {
        return userService.getListByAccounts(accounts, compId);
    }

    /**
     * 新增用户
     *
     * @param user 用户视图对象
     */
    @Mapping("/add")
    @AuthPerm(Perms.USER_ADD)
    @Log(module = "用户管理", businessType = BusinessType.ADD)
    public ApiResult add(SysUserDTO user) throws Exception {
        userService.add(user);
        return ApiResult.ok();
    }

    /**
     * 更新用户信息
     *
     * @param user 用户视图对象
     */
    @Mapping("/update")
    @AuthPerm(Perms.USER_UPDATE)
    @Log(module = "用户管理", businessType = BusinessType.UPDATE)
    public ApiResult update(SysUserDTO user) throws Exception {
        userService.update(user);
        return ApiResult.ok();
    }

    /**
     * 更新用户状态
     *
     * @param id     用户ID
     * @param enable 用户状态
     */
    @Mapping("/updateStatus")
    @AuthPerm(Perms.USER_UPDATE)
    @Log(module = "用户管理", businessType = BusinessType.UPDATE)
    public ApiResult updateStatus(@NotNull(message = "用户ID不能为空") Long id,
                                  @NotNull(message = "是否启用不能为空") Boolean enable) {
        userService.updateStatus(id, enable);
        return ApiResult.ok();
    }

    /**
     * 更新用户是否为域用户
     *
     * @param id     用户ID
     * @param adUser 是否域用户
     */
    @Mapping("/updateAdUser")
    @AuthPerm(Perms.USER_UPDATE)
    @Log(module = "用户管理", businessType = BusinessType.UPDATE)
    public ApiResult updateAdUser(@NotNull(message = "用户ID不能为空") Long id,
                                  @NotNull(message = "用户状态不能为空") Boolean adUser) {
        userService.updateAdUser(id, adUser);
        return ApiResult.ok();
    }

    /**
     * 解绑指定用户的登录令牌（TOTP）（超级管理员或公司/租户管理员）
     *
     * @param userId 用户ID
     */
    @Mapping("/unbindTotp")
    @Admin
    @Log(module = "用户管理", businessType = BusinessType.UPDATE)
    public ApiResult unbindTotp(@NotNull(message = "用户ID不能为空") Long userId) {
        totpService.deactivate(userId, false);
        return ApiResult.ok();
    }

    @Mapping("/getAvatar")
    @Get
    public void getAvatar(Long userId) {
        var userInfo = userService.getUserInfo(userId == null ? AuthSupport.getLoginIdNotNull() : userId);
        if (userInfo.getAvatar() != null) {
            fileService.readToResponse(userInfo.getAvatar(), Context.current(), false);
        }
    }

    //直接上传头像并更新
    @Mapping("/updateAvatar")
    @Log(module = "用户管理", businessType = BusinessType.UPDATE)
    public void updateAvatar(UploadedFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            userService.updateAvatar(AuthSupport.getLoginIdNotNull(), null);
        } else {
            userService.updateAvatar(AuthSupport.getLoginIdNotNull(), fileService.save(file.getContentAsBytes(), file.getName(), null));
        }
    }

    //仅上传头像文件
    @Mapping("/uploadAvatar")
    public Long uploadAvatar(UploadedFile file) throws IOException {
        AssertUtils.isTrue(file != null && !file.isEmpty(), "文件不能为空");
        return fileService.save(file.getContentAsBytes(), file.getName(), null);
    }

    /**
     * 批量新增用户，通过SSE流式返回进度消息
     *
     * @param file  上传的excel文件
     * @param cover 是否覆盖数据
     */
    @Mapping("/batchImport")
    @AuthPerm(Perms.USER_IMPORT)
    @Log(module = "用户管理", businessType = BusinessType.BATCH_IMPORT)
    public SseEmitter batchImport(UploadedFile file, @NotNull(message = "是否覆盖不能为空") Boolean cover) {
        return new SseEmitter(-1L // 超时时间，超过该时间后当前的SSE连接会被关闭，此后如再发送消息会报错，-1表示不超时，但仍有闲置超时限制（server.http.idleTimeout）
        ).onError(e -> log.error("/user/batchImport error", e))
                .onInited(s -> {// SSE连接初始化完成后开始进行导入操作
                    //SSE是异步的，故而不能通过在接口添加@Transaction注解来开启事务，只能通过手动开启事务来保证数据一致性
                    //transaction在被自动close的时候如果没有提交事务，会自动回滚事务
                    ScopedValue.where(ExcelUtils.getSseEmitter(), s).run(() -> {
                        try (Transaction transaction = DbUtils.beginTransaction()) {
                            final int[] batch = {1};
                            int[] total = {0};
                            // 因为是流式读取excel，无法知晓一共有多少行数据，所以只能处理一批就发送这一批的进度给前端，无法提供整体的进度数据
                            ExcelUtils.importExcel(file, SysUserDTO.class, 200, userList -> {
                                ExcelUtils.sendSseMsg("正在导入第" + batch[0] + "批，共" + userList.size() + "条数据");
                                userService.batchImport(userList, cover);
                                batch[0]++;
                                total[0] += userList.size();
                            });
                            // 必须要有一条这个消息告诉前端已经完成，不然连接关闭时前端不知道是正常关闭还是异常关闭，直接会提示“连接已关闭，尚未收到已完成的消息”
                            ExcelUtils.sendSseMsg("导入完成，共" + total[0] + "条数据", ExcelUtils.SseMsgType.SUCCESS);
                            transaction.commit();
                        } catch (Throwable e) {
                            ExcelUtils.sendSseMsg("导入出错：" + e.getMessage(), ExcelUtils.SseMsgType.ERROR);
                            if (e instanceof BusinessException) {
                                log.error("/user/batchImport error\n{}", e.getMessage());
                            } else {
                                log.error("/user/batchImport error", e);
                            }
                            ExcelUtils.sendSseMsg("导入结束", ExcelUtils.SseMsgType.ERROR);
                        }
                    });
                    s.complete();
                }).onSendPost(sseEvent -> sseEvent);
    }

    /**
     * 删除用户
     *
     * @param id 用户ID
     */
    @Mapping("/delete")
    @AuthPerm(Perms.USER_DELETE)
    @Log(module = "用户管理", businessType = BusinessType.DELETE)
    public ApiResult delete(@NotNull(message = "用户ID不能为空") Long id) {
        userService.delete(id);
        return ApiResult.ok();
    }

    /**
     * 批量删除用户
     *
     * @param ids 用户ID列表
     */
    @Mapping("/deleteList")
    @AuthPerm(Perms.USER_DELETE)
    @Log(module = "用户管理", businessType = BusinessType.DELETE)
    public ApiResult delete(@Body List<Long> ids) {
        AssertUtils.notEmpty(ids, "id列表不应为空！");
        userService.delete(ids);
        return ApiResult.ok();
    }

    @Mapping("/updatePwd")
    @Log(module = "用户管理", businessType = BusinessType.UPDATE)
    @SuppressWarnings("deprecation")
    public void updatePwd(@NotNull(message = "旧密码不能为空") String oldPwd,
                          @NotNull(message = "新密码不能为空") String newPwd) {
        var rawOldPwd = RsaUtils.isOaepMode() ? RsaUtils.decryptByPrivateKeyOaep(oldPwd) : RsaUtils.decryptByPrivateKey(oldPwd);
        var rawNewPwd = RsaUtils.isOaepMode() ? RsaUtils.decryptByPrivateKeyOaep(newPwd) : RsaUtils.decryptByPrivateKey(newPwd);
        userService.updatePwd(rawOldPwd, rawNewPwd);
    }

    @Mapping("/resetPwd")
    @AuthPerm(Perms.USER_RESET_PWD)
    @Log(module = "用户管理", businessType = BusinessType.UPDATE)
    public ApiResult resetPwd(@NotNull(message = "用户ID不能为空") Long id) throws Exception {
        return ApiResult.ok(null, userService.resetPwd(id));
    }

    /**
     * 导出用户信息（因用户数据少，故做全量导出，未做流式处理）
     *
     * @param query 筛选条件
     */
    @Mapping("/export")
    @Get
    @AuthPerm(Perms.USER_EXPORT)
    public void export(@Validated UserPageListQuery query) {
        ExcelUtils.exportExcel(userService.getList(query, null), "用户表");
    }

    /**
     * 导出模板
     */
    @Mapping("/exportTemplate")
    @AuthPerm(Perms.USER_IMPORT)
    public void exportTemplate() {
        SysUserDTO sysUserVo = new SysUserDTO();
        sysUserVo.setId(IdUtils.getId());
        sysUserVo.setAccount("06666");
        sysUserVo.setName("名字");
        sysUserVo.setGender(Gender.MAN);
        sysUserVo.setPersonType(SysUserEntity.PERSON_TYPE_INTERNAL);
        sysUserVo.setEmail("xxxx@spchemicals.com");
        sysUserVo.setPhone("13888888888");
        sysUserVo.setCompAdmin(false);
        sysUserVo.setAduser(true);
        sysUserVo.setDescribe("用户描述");
        sysUserVo.setOverdueTime(LocalDateTime.now());
        sysUserVo.setEnable(true);
        ExcelUtils.exportExcel(List.of(sysUserVo), "用户表");
    }
}
