package com.openloom.core.controller.bizModule;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.bizModule.SysBizModuleDTO;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.service.bizModule.IBizModelService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

@Controller
@Mapping("/bizModule")
@Valid
@XSlf4j
public class BizModuleController {
    @Inject
    private IBizModelService bizModelService;

    @Mapping("/getModuleList")
    public List<SysBizModuleDTO> getModuleList() {
        return bizModelService.getModelList();
    }

    @SuperAdmin
    @Mapping("/addOrUpdateModule")
    public void addOrUpdateModule(SysBizModuleDTO dto) {
        bizModelService.addOrUpdateModel(dto);
    }

    @SuperAdmin
    @Log(module = "业务模块-模块", businessType = BusinessType.DELETE)
    @Mapping("/deleteModule")
    public void deleteModule(Long id) {
        bizModelService.deleteModel(id);
    }

    @Mapping("/getBusinessList")
    public List<SysBusinessDTO> getBusinessList(Long moduleId) {
        return bizModelService.getBusinessByModelId(moduleId);
    }

    @SuperAdmin
    @Mapping("/getBusiness")
    public SysBusinessDTO getBusiness(Long id) {
        return bizModelService.getBusinessById(id);
    }

    @SuperAdmin
    @Mapping("/addOrUpdateBusiness")
    public void addOrUpdateBusiness(SysBusinessDTO dto) {
        bizModelService.addOrUpdateBusiness(dto);
    }

    @SuperAdmin
    @Log(module = "业务模块-业务", businessType = BusinessType.DELETE)
    @Mapping("/deleteBusiness")
    public void deleteBusiness(Long id) {
        bizModelService.deleteBusiness(id);
    }
}
