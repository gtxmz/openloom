package com.openloom.core.controller.api;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.api.ApiConfigQuery;
import com.openloom.core.domain.api.SimpleApiClientDTO;
import com.openloom.core.domain.api.SysApiClientDTO;
import com.openloom.core.domain.api.SysApiConfigDTO;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.kernel.common.LabelValue;
import com.openloom.core.service.api.IApiConfigService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

@Controller
@Mapping("/apiConfig")
@Valid
@XSlf4j
@Post
public class ApiConfigController {
    @Inject
    private IApiConfigService apiConfigService;

    @Mapping("/clientList")
    @AuthPerm(Perms.API_CONFIG_LIST)
    public List<SysApiClientDTO> clientList() {
        return apiConfigService.getClientList();
    }

    @Mapping("/simpleClientList")
    @AuthPerm(Perms.API_CONFIG_LIST)
    public List<SimpleApiClientDTO> simpleClientList() {
        return apiConfigService.getSimpleClientList();
    }

    @Mapping("/addOrUpdateClient")
    @SuperAdmin
    @Log(businessType = BusinessType.ADD_OR_UPDATE, module = "外部接口-客户端")
    public void addOrUpdateClient(@Validated @NotNull(message = "参数不能为null") SysApiClientDTO dto) {
        apiConfigService.addOrUpdateClient(dto);
    }

    @Mapping("/deleteClient")
    @SuperAdmin
    @Log(businessType = BusinessType.DELETE, module = "外部接口-客户端")
    public void deleteClient(@NotNull(message = "参数不能为null") List<Long> ids) {
        apiConfigService.deleteClient(ids);
    }

    @Mapping("/labelValueList")
    @AuthPerm(Perms.API_CONFIG_LIST)
    public List<LabelValue> labelValueList() {
        return apiConfigService.getLabelValueList();
    }

    @Mapping("/list")
    @AuthPerm(Perms.API_CONFIG_LIST)
    public EasyPageResult<SysApiConfigDTO> list(ApiConfigQuery query) {
        return apiConfigService.getPageList(query);
    }

    @Mapping("/addOrUpdate")
    @SuperAdmin
    @Log(businessType = BusinessType.ADD_OR_UPDATE, module = "外部接口")
    public ApiResult addOrUpdate(@Validated @NotNull(message = "参数不能为null") SysApiConfigDTO dto) {
        if (dto.getId() == null) {
            apiConfigService.add(dto);
        } else {
            apiConfigService.update(dto);
        }
        return ApiResult.ok();
    }

    @Mapping("/delete")
    @SuperAdmin
    @Log(businessType = BusinessType.DELETE, module = "外部接口")
    public ApiResult delete(@NotNull(message = "参数不能为null") @Validated List<Long> ids) {
        apiConfigService.delete(ids);
        return ApiResult.ok();
    }
}
