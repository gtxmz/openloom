package com.openloom.core.controller.company;

import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.company.SysCompDTO;
import com.openloom.core.service.company.ICompanyService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

@Controller
@Mapping("/company")
@Post
@Valid
public class CompanyController {
    @Inject
    private ICompanyService companyService;

    @Mapping("/list")
    @SuperAdmin
    public Object getList() {
        return companyService.getList();
    }

    @Mapping("/addOrUpdate")
    @SuperAdmin
    @Log(module = "公司/租户", businessType = BusinessType.ADD_OR_UPDATE)
    public void addOrUpdate(@Validated SysCompDTO dto) {
        if (dto.getId() == null) {
            companyService.add(dto);
        } else {
            companyService.update(dto);
        }
    }

    @Mapping("/changeStatus")
    @SuperAdmin
    @Log(module = "公司/租户", businessType = BusinessType.ADD_OR_UPDATE)
    public void setEnable(@NotNull(message = "公司/租户ID不能为空") Long id, @NotNull(message = "状态不能为空") Boolean enable) {
        companyService.changeStatus(id, enable);
    }
}
