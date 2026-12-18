package com.openloom.standalone;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.core.startup.CorePluginStarted;
import com.openloom.core.startup.StandaloneDeployment;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.core.AppContext;
import org.noear.solon.core.Plugin;

@XSlf4j
public class StandalonePlugin implements Plugin {
    @Override
    public void start(AppContext context) {
        log.info("OpenloomStandalonePlugin: starting...");
        if (context.getBean(CorePluginStarted.class) == null) {
            throw new IllegalStateException("CorePluginStarted 未注册：core 插件必须先于 standalone 启动");
        }
        if (Solon.cfg().getBool(ConfigKey.CLUSTER_ENABLED, false)) {
            var errMsg = "当前配置为集群模式却加载了单机版依赖，请检查！";
            System.out.println(errMsg);
            throw new BusinessException(errMsg);
        }
        context.beanScan(StandalonePlugin.class);
        // 部署形态标记：供 core 的部署断言校验形态互斥
        context.wrapAndPut(StandaloneDeployment.class, new StandaloneDeployment());
        log.info("OpenloomStandalonePlugin: start completed");
    }
}
