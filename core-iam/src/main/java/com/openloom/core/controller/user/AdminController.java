package com.openloom.core.controller.user;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.RateLimit;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.domain.user.AdminAddDTO;
import com.openloom.core.domain.user.SysAdminListVO;
import com.openloom.core.service.user.IAdminService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

/**
 * 超管账号管理（仅超级管理员可访问）：查看超管账号列表、新增超管账号
 * <p>
 * 不提供修改与删除能力；新增前须校验操作者本人令牌动态码（未绑定令牌不允许新增）
 */
@Controller
@Mapping("/admin")
@Valid
@XSlf4j
@Post
@SuperAdmin
public class AdminController {
    @Inject
    private IAdminService adminService;

    /**
     * 超管账号列表（不含密码/盐/令牌密钥）
     *
     * @return 超管账号列表
     */
    @Mapping("/list")
    public List<SysAdminListVO> list() {
        return adminService.getAdminList();
    }

    /**
     * 新增超管账号：校验操作者本人令牌动态码通过后创建，初始密码由系统随机生成
     *
     * @param dto 新增参数（账号/姓名/操作者动态码）
     * @return RSA加密后的初始密码（前端解密后仅展示一次）
     */
    @Mapping("/add")
    @RateLimit(scene = RateLimitScene.TOTP_ADMIN_ADD)
    @Log(module = "超级管理员", businessType = BusinessType.ADD)
    public ApiResult add(AdminAddDTO dto) {
        return ApiResult.ok(null, adminService.addAdmin(dto));
    }
}
