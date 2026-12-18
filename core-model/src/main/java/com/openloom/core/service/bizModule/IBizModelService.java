package com.openloom.core.service.bizModule;

import com.openloom.core.domain.bizModule.SysBizModuleDTO;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.domain.role.RoleBizPermNodeDTO;

import java.util.List;

public interface IBizModelService {
    void addOrUpdateModel(SysBizModuleDTO dto);

    void deleteModel(Long id);

    List<SysBizModuleDTO> getModelList();

    SysBizModuleDTO getModelById(Long id);

    void addOrUpdateBusiness(SysBusinessDTO dto);

    void deleteBusiness(Long id);

    List<SysBusinessDTO> getBusinessByModelId(Long modelId);

    SysBusinessDTO getBusinessById(Long id);

    /**
     * 查询模块-业务列表（模块全量平铺，业务仅含启用的），供角色业务权限配置选择使用
     *
     * @return 模块-业务节点列表
     */
    List<RoleBizPermNodeDTO> getModelBusinessList();
}
