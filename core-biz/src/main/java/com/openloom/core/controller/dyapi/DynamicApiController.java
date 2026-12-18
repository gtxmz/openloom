package com.openloom.core.controller.dyapi;

import com.openloom.common.annotation.Log;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.dyapi.DyApiDebugDTO;
import com.openloom.core.domain.dyapi.DyApiQuery;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import com.openloom.core.service.dyapi.IDynamicApiService;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;


/**
 * 动态API接口
 */
@Controller
@XSlf4j
@Valid
public class DynamicApiController {
    @Inject
    private IDynamicApiService dyApiService;

    @Mapping("/dyApi/getById")
    @SuperAdmin
    public Object getById(@NotNull(message = "请求参数不能为null") Long id) throws InterruptedException {
        dyApiService.assertHttpOriginByIds(List.of(id));
        return dyApiService.getById(id);
    }

    @Mapping("/dyApi/**")
    @Log(module = "动态API", businessType = BusinessType.OTHER)
    @AuthIgnore//控制器层不要求必须要登录才能访问，具体的权限控制需要在动态API配置中设置或者在接口脚本代码中控制
    public Object api(Context ctx) {
        return dyApiService.execute(ctx, "/dyApi");
    }

    @Mapping("/dyApi/list")
    @SuperAdmin
    public Object list(DyApiQuery query) {
        return dyApiService.getPageList(query);
    }

    @Mapping("/dyApi/saveDraft")
    @SuperAdmin
    public Object saveDraft(@NotNull(message = "请求参数不能为null") SysDyApiDTO dto) {
        dyApiService.assertHttpOrigin(dto);
        return dyApiService.saveDraft(dto);
    }

    @Mapping("/dyApi/publish")
    @SuperAdmin
    public Object publish(@NotNull(message = "请求参数不能为null") SysDyApiDTO dto) {
        dyApiService.assertHttpOrigin(dto);
        return dyApiService.publish(dto);
    }

    @Mapping("/dyApi/getVersions")
    @SuperAdmin
    public Object getVersions(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "页码不能为空") Integer pageNum,
                              @NotNull(message = "每页条数不能为空") Integer pageSize) {
        dyApiService.assertHttpOriginByIds(List.of(id));
        return dyApiService.getVersions(id, pageNum, pageSize);
    }

    @Mapping("/dyApi/restoreVersion")
    @SuperAdmin
    public void restoreVersion(@NotNull(message = "id不能为空") Long id,
                               @NotNull(message = "版本号不能为空") Integer version) {
        dyApiService.assertHttpOriginByIds(List.of(id));
        dyApiService.restoreVersion(id, version);
    }

    @Mapping("/dyApi/deleteVersion")
    @SuperAdmin
    public void deleteVersion(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "版本号不能为空") Integer version) {
        dyApiService.assertHttpOriginByIds(List.of(id));
        dyApiService.deleteVersion(id, version);
    }

    @Mapping("/dyApi/delete")
    @SuperAdmin
    public void delete(@NotNull(message = "请求参数不能为null") Long id) {
        dyApiService.assertHttpOriginByIds(List.of(id));
        dyApiService.delete(List.of(id));
    }

    @Mapping("/dyApi/changeStatus")
    @SuperAdmin
    public void changeStatus(@NotNull(message = "请求参数不能为null") List<Long> ids, @NotNull(message = "是否启用不能为空") Boolean enable) {
        dyApiService.assertHttpOriginByIds(ids);
        dyApiService.changeStatus(ids, enable);
    }

    @Mapping("/dyApi/debug")
    @SuperAdmin
    public Object debug(Context ctx) {
        String payload = ctx.param("__payload__");
        AssertUtils.notEmpty(payload, "调试参数不能为空");
        DyApiDebugDTO dto = JsonUtils.deserialize(payload, DyApiDebugDTO.class);
        // 剔除传输载荷，避免脚本遍历参数时读到
        ctx.paramMap().remove("__payload__");
        return dyApiService.debug(dto, ctx);
    }

    @Mapping("/dyApi/inferFields")
    @SuperAdmin
    public Object inferFields(@NotNull(message = "请求参数不能为null") DyApiDebugDTO dto) {
        return dyApiService.inferFields(dto);
    }

    @Mapping("/dyApi/metaTables")
    @SuperAdmin
    public Object metaTables(@Nullable String dsName) {
        return dyApiService.metaTables(dsName);
    }

    @Mapping("/dyApi/metaColumns")
    @SuperAdmin
    public Object metaColumns(@Nullable String dsName, @NotNull(message = "表名不能为空") String table) {
        return dyApiService.metaColumns(dsName, table);
    }

    @Mapping("/dyApi/responseFields")
    @SuperAdmin
    public Object responseFields(@NotNull(message = "接口路径不能为空") String path) {
        return dyApiService.responseFields(path);
    }

    @Mapping("/dyApi/validateDraft")
    @SuperAdmin
    public Object validateDraft(@NotNull(message = "请求参数不能为null") SysDyApiDTO dto) {
        return dyApiService.validateDraft(dto);
    }
}
