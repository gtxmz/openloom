package com.openloom.core.startup;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.monitor.IMonitorNodeService;
import com.openloom.core.service.plugin.IPluginCoordinator;
import com.openloom.core.service.security.IRateLimiterService;
import com.openloom.core.service.task.IJobCoordinator;
import com.openloom.core.service.task.IJobFireQueryService;
import com.openloom.core.utils.ClusterUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.core.AppContext;

/**
 * 部署形态断言：启动期集中校验「形态标记恰一个」与「必需服务实现恰一个」。
 * <p>形态互斥此前分散在各插件里，只校验配置；若误同时引入 standalone 与 cluster 依赖，
 * 会出现两套缓存/锁/事件总线实现同时注册、按类型注入结果不确定的问题。本断言把这类装配错误
 * 在启动期直接暴露，避免带病启动。</p>
 * <p>执行时机：插件 start 均已完成（标记已注册），{@code @Init} 在全部 bean 加载后执行。</p>
 */
@XSlf4j
@Component
public class DeploymentAssertion {
    /**
     * 启动期校验，失败即中断启动
     */
    @Init
    public void verify() {
        var context = Solon.context();
        var standalone = context.getBean(StandaloneDeployment.class) != null;
        var cluster = context.getBean(ClusterDeployment.class) != null;
        AssertUtils.isTrue(standalone ^ cluster, "部署形态必须且只能装配一个：standalone 或 cluster");
        AssertUtils.isTrue(cluster == ClusterUtils.isClusterMode(),
                "部署依赖与配置 " + ConfigKey.CLUSTER_ENABLED + " 不一致：请检查引入的模块与配置");
        assertSingle(context, ILeaderService.class);
        assertSingle(context, INodeRegistryService.class);
        assertSingle(context, ICacheService.class);
        assertSingle(context, ILockService.class);
        assertSingle(context, IEventBusService.class);
        assertSingle(context, IMonitorNodeService.class);
        assertSingle(context, IRateLimiterService.class);
        assertSingle(context, IJobCoordinator.class);
        assertSingle(context, IJobFireQueryService.class);
        assertSingle(context, IFileService.class);
        assertSingle(context, IPluginCoordinator.class);
        log.info("部署形态校验通过：{}", cluster ? DeploymentMode.CLUSTER : DeploymentMode.STANDALONE);
    }

    /**
     * 断言某类服务在容器中恰有一个实现
     *
     * @param context 容器
     * @param type    服务类型
     */
    private static <T> void assertSingle(AppContext context, Class<T> type) {
        var beans = context.getBeansOfType(type);
        AssertUtils.isTrue(beans.size() == 1,
                "服务 " + type.getName() + " 必须恰有一个实现，实际：" + beans.size());
    }
}
