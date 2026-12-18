package com.openloom.cluster;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.AssertUtils;
import com.openloom.cluster.leader.MasterState;
import com.openloom.core.startup.ClusterDeployment;
import com.openloom.core.startup.CorePluginStarted;
import com.openloom.core.utils.ClusterUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.core.AppContext;
import org.noear.solon.core.Plugin;

@XSlf4j
public class ClusterPlugin implements Plugin {
    @Override
    public void start(AppContext context) {
        log.info("OpenloomClusterPlugin: starting...");
        if (context.getBean(CorePluginStarted.class) == null) {
            throw new IllegalStateException("CorePluginStarted 未注册：core 插件必须先于 cluster 启动");
        }
        AssertUtils.isTrue(Solon.cfg().getBool(ConfigKey.CLUSTER_ENABLED, false), "当前配置为单机模式却加载了集群版依赖，请检查！");
        context.beanScan(ClusterPlugin.class);
        // 动态化主节点判定：集群启动初期为从节点，选主持有租约后才切换
        var masterState = context.getBean(MasterState.class);
        ClusterUtils.install(masterState::isLeader, null, masterState::epoch);
        // 部署形态标记：供 core 的部署断言校验形态互斥
        context.wrapAndPut(ClusterDeployment.class, new ClusterDeployment());
        log.info("OpenloomClusterPlugin: start completed");
    }
}
