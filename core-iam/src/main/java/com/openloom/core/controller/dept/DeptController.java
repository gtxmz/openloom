package com.openloom.core.controller.dept;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.dept.DepListQuery;
import com.openloom.core.domain.dept.SysDeptDTO;
import com.openloom.core.service.dept.IDeptService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

@Controller
@Mapping("/dept")
@Post
@Valid
@XSlf4j
public class DeptController {
    @Inject
    private IDeptService deptService;

    /**
     * 获取简单的部门树形结构（前端需要的通用树形结构）
     *
     * @return 部门的树形结构
     */
    @Mapping("/getSimpleTree")
    public ApiResult getSimpleTree(Long compId) {
        var currentCompId = AuthSupport.getCompIdNotNull();
        if (compId == null) {
            compId = currentCompId;
        } else if (!compId.equals(currentCompId)) {
            AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), "非超级管理员不能查询跨公司/租户的数据");
        }
        return ApiResult.ok(deptService.getSimpleTree(compId));
    }

    /**
     * 获取部门树形结构
     *
     * @return 部门的树形结构
     */
    @Mapping("/getList")
    @AuthPerm(Perms.DEPT_LIST)
    public ApiResult getList(DepListQuery query) {
        return ApiResult.ok(deptService.getPageList(query));
    }

    @Mapping("/addOrUpdate")
    @AuthPerm(Perms.DEPT_EDIT)
    @Log(module = "部门管理", businessType = BusinessType.ADD_OR_UPDATE)
    public ApiResult addOrUpdate(SysDeptDTO dto) {
        deptService.addOrUpdate(dto);
        return ApiResult.ok();
    }

    @Mapping("/delete")
    @AuthPerm(Perms.DEPT_DELETE)
    @Log(module = "部门管理", businessType = BusinessType.DELETE)
    public ApiResult delete(List<Long> ids) {
        deptService.delete(ids);
        return ApiResult.ok();
    }

    @Mapping("/changeStatus")
    @AuthPerm(Perms.DEPT_EDIT)
    @Log(module = "部门管理", businessType = BusinessType.UPDATE)
    public void changeStatus(@NotNull(message = "id不能为空") Long id, @NotNull(message = "是否启用不能为空") Boolean enable) {
        deptService.changeStatus(id, enable);
    }
}
