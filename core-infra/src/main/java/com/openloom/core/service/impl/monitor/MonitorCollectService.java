package com.openloom.core.service.impl.monitor;

import com.openloom.core.service.log.ILogService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.annotation.Scheduled;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;
import org.noear.solon.validation.annotation.Valid;

import com.openloom.core.constant.JobName;

/**
 * 系统监控采集调度
 * <p>
 * 只注册一个分钟任务：采样 -> 发布实时快照 -> 异步刷新磁盘 -> 落库。
 * 无人打开监控页面时后端只有这一条链路；实时数据由页面请求按需触发。
 * 任务常驻注册（启动时不按开关决定是否注册），开关在采集方法内判断，保证运行期改配置立即生效。
 */
@Component
@Valid
@XSlf4j
public class MonitorCollectService {
    /**
     * 每分钟第0秒采集一次
     */
    private static final String MONITOR_CRON = "0 * * * * ?";

    @Inject
    private IJobManager jobManager;
    @Inject
    private ILogService logService;

    @Init
    public void init() {
        // 集群模式下每个节点都必须采集自己，不能只让主节点注册
        if (!jobManager.jobExists(JobName.MONITOR_COLLECT)) {
            Scheduled scheduled = new ScheduledAnno()
                    .name(JobName.MONITOR_COLLECT)
                    .cron(MONITOR_CRON)
                    .enable(true)
                    .zone("Asia/Shanghai");
            jobManager.jobAdd(JobName.MONITOR_COLLECT, scheduled, _ -> logService.collectMonitor());
        }
        // 启动预热磁盘快照，避免首次落库前页面磁盘卡长时间为空
        MonitorSupport.refreshDiskAsync();
    }
}
