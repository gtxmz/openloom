package com.openloom.core.controller.dydatasource;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceDTO;
import com.openloom.core.service.dydatasource.IDynamicDataSourceService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;

@Controller
@Mapping("/master/dyDataSource")
@Post
public class DynamicDataSourceController {
    @Inject
    private IDynamicDataSourceService dyDataSourceService;

    @Mapping("/list")
    public Object getList() {
        return dyDataSourceService.getList();
    }

    @Mapping("/getDataSourceConfigs")
    public Object getDataSourceConfigs() {
        return dyDataSourceService.getDataSourceConfigs();
    }

    @Mapping("/add")
    @Log(module = "动态数据源", businessType = BusinessType.ADD)
    public void add(SysDynamicDataSourceDTO dto) {
        dyDataSourceService.add(dto);
    }

    @Mapping("/update")
    @Log(module = "动态数据源", businessType = BusinessType.UPDATE)
    public void update(SysDynamicDataSourceDTO dto) {
        dyDataSourceService.update(dto);
    }

    @Mapping("/start")
    @Log(module = "动态数据源", businessType = BusinessType.OTHER)
    public void start(Long id) {
        dyDataSourceService.start(id);
    }

    @Mapping("/stop")
    @Log(module = "动态数据源", businessType = BusinessType.OTHER)
    public void stop(Long id) {
        dyDataSourceService.stop(id);
    }

    @Mapping("/delete")
    @Log(module = "动态数据源", businessType = BusinessType.DELETE)
    public void delete(Long id) {
        dyDataSourceService.delete(id);
    }
}
