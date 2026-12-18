package com.openloom.core.service.impl.script;

import com.openloom.core.script.ScriptConfigProvider;
import com.openloom.core.script.ScriptConfigProviders;
import com.openloom.core.service.config.IConfigService;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

/**
 * 把业务配置服务适配为脚本内核的配置端口，内核因此不直接依赖 core 的服务包。
 */
@Component
public class ScriptConfigProviderInitializer {

    @Inject
    private IConfigService configService;

    @Init
    public void init() {
        ScriptConfigProviders.register(new ScriptConfigProvider() {
            @Override
            public Boolean getBoolean(String key) {
                return configService.getBoolean(key);
            }

            @Override
            public Integer getInteger(String key) {
                return configService.getInteger(key);
            }

            @Override
            public String getString(String key) {
                return configService.getString(key);
            }

            @Override
            public Long getLong(String key) {
                return configService.getLong(key);
            }
        });
    }
}
