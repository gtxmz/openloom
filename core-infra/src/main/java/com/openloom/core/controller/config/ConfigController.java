package com.openloom.core.controller.config;

import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.config.SimpleConfigDTO;
import com.openloom.core.domain.config.SysConfigDTO;
import com.openloom.core.service.config.IConfigService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

@Controller
@Mapping("/config")
@Valid
@XSlf4j
@Post
public class ConfigController {
    @Inject
    private IConfigService configService;

    @Mapping("/list")
    @AuthPerm(Perms.CONFIG_LIST)
    public Object list(SysConfigDTO query) {
        return configService.getList(query);
    }

    @Mapping("/addOrUpdate")
    @Log(module = "参数配置", businessType = BusinessType.ADD_OR_UPDATE)
    @SuperAdmin
    public void addOrUpdate(SysConfigDTO config) {
        configService.addOrUpdate(config);
    }

    @Mapping("/batchUpdate")
    @Log(module = "参数配置", businessType = BusinessType.UPDATE)
    @SuperAdmin
    public void batchUpdate(List<SimpleConfigDTO> list) {
        configService.batchUpdate(list);
    }

    @Mapping("/delete")
    @Log(module = "参数配置", businessType = BusinessType.DELETE)
    @SuperAdmin
    public void delete(Long id) {
        configService.remove(id);
    }

    @Mapping("/reloadCache")
    @Log(module = "参数配置", businessType = BusinessType.UPDATE)
    @AuthPerm(Perms.CONFIG_REFRESH_CACHE)
    public void reloadCache() {
        configService.reloadCache();
    }
}
