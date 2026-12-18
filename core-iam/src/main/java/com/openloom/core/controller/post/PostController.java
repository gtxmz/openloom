package com.openloom.core.controller.post;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.post.PostListQuery;
import com.openloom.core.domain.post.SysPostDTO;
import com.openloom.core.service.post.IPostService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.*;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

@Controller
@Mapping("/post")
@Post
@XSlf4j
public class PostController {
    @Inject
    private IPostService postService;

    /**
     * 获取岗位树（前端通用树形结构），用于展示或选择岗位
     */
    @Mapping("/getSimpleTree")
    public ApiResult getSimpleTree(Long compId) {
        var currentCompId = AuthSupport.getCompIdNotNull();
        if (compId == null) {
            compId = currentCompId;
        } else if (!compId.equals(currentCompId)) {
            AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), "非超级管理员不能查询跨公司/租户的数据");
        }
        return ApiResult.ok(postService.getSimpleTree(compId));
    }

    /**
     * 获取岗位列表
     */
    @Mapping("/getList")
    @AuthPerm(Perms.POST_LIST)
    public ApiResult getList(PostListQuery query) {
        return ApiResult.ok(postService.getPageList(query));
    }

    /**
     * 新增或更新
     *
     * @param dto 岗位信息（包含与部门、菜单、角色、资源的关联关系）
     */
    @Mapping("/addOrUpdate")
    @AuthPerm(Perms.POST_EDIT)
    @Log(module = "岗位管理", businessType = BusinessType.ADD_OR_UPDATE)
    public ApiResult addOrUpdate(SysPostDTO dto) {
        postService.addOrUpdate(dto);
        return ApiResult.ok();
    }

    /**
     * 删除岗位
     *
     * @param ids 岗位id列表
     */
    @Mapping("/delete")
    @AuthPerm(Perms.POST_DELETE)
    @Log(module = "岗位管理", businessType = BusinessType.DELETE)
    public ApiResult delete(List<Long> ids) {
        postService.deletePost(ids);
        return ApiResult.ok();
    }

    @Mapping("/changeStatus")
    @AuthPerm(Perms.POST_EDIT)
    @Log(module = "岗位管理", businessType = BusinessType.UPDATE)
    public void changeStatus(@NotNull(message = "id不能为空") Long id, @NotNull(message = "是否启用不能为空") Boolean enable) {
        postService.changeStatus(id, enable);
    }

    @Mapping("/getUserList")
    @AuthPerm(Perms.POST_LIST)
    public Object getUserList(Long postId) {
        return ApiResult.ok(postService.getSimpleUserList(postId));
    }
}
