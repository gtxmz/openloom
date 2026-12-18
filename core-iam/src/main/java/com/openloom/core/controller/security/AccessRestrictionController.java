package com.openloom.core.controller.security;

import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.security.SysArDTO;
import com.openloom.core.service.security.IAccessRestrictionService;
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
@Mapping("/ar")
@Post
@Valid
@XSlf4j
public class AccessRestrictionController {
    @Inject
    private IAccessRestrictionService arService;

    @Mapping("/list")
    @AuthPerm(Perms.AR_LIST)
    public List<SysArDTO> list() {
        return arService.getList();
    }

    @Mapping("/refresh")
    @AuthPerm(Perms.AR_LIST)
    @Log(businessType = BusinessType.UPDATE, module = "访问限制-刷新缓存")
    public void refresh() {
        arService.refresh();
    }

    @Mapping("/viewCache")
    @AuthPerm(Perms.AR_LIST)
    public List<SysArDTO> viewCache() {
        return arService.getCacheList();
    }

    @Mapping("/addOrUpdate")
    @AuthPerm(Perms.AR_EDIT)
    @Log(businessType = BusinessType.ADD_OR_UPDATE, module = "访问限制")
    public void addOrUpdate(@Validated @NotNull(message = "参数不能为null") SysArDTO dto) {
        if (dto.getId() == null) {
            arService.add(dto);
        } else {
            arService.update(dto);
        }
    }

    @Mapping("/delete")
    @AuthPerm(Perms.AR_DELETE)
    @Log(businessType = BusinessType.DELETE, module = "访问限制")
    public void delete(@NotNull(message = "id不能为空") List<Long> ids) {
        arService.delete(ids);
    }
}
