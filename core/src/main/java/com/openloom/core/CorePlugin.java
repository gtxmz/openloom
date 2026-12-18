package com.openloom.core;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.basic.entity.ColumnEntityMappingRule;
import com.easy.query.core.basic.entity.EntityMappingRule;
import com.easy.query.core.basic.extension.listener.JdbcExecutorListener;
import com.easy.query.core.basic.jdbc.executor.EntityExpressionExecutor;
import com.easy.query.core.basic.thread.ShardingExecutorService;
import com.easy.query.core.bootstrapper.EasyQueryBuilderConfiguration;
import com.easy.query.core.configuration.EasyQueryOption;
import com.easy.query.core.configuration.QueryConfiguration;
import com.easy.query.core.configuration.dialect.SQLKeyword;
import com.easy.query.core.configuration.nameconversion.NameConversion;
import com.easy.query.core.expression.builder.core.ValueFilterFactory;
import com.easy.query.core.job.EasyTimeJobManager;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CachePut;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.DbLock;
import com.openloom.common.annotation.Lock;
import com.openloom.core.annotation.auth.Admin;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.JobName;
import com.openloom.core.converter.*;
import com.openloom.core.domain.db.DataSourceName;
import com.openloom.core.interceptor.*;
import com.openloom.core.listener.EasyQueryJdbcExecutorListener;
import com.openloom.core.service.impl.bizDesign.BizDesignDbViewStartupInitializer;
import com.openloom.core.service.impl.id.IdWorkerInitializer;
import com.openloom.core.startup.CorePluginStarted;
import com.openloom.core.startup.SeedDataInitializer;
import com.openloom.core.startup.StartupWarmup;
import com.openloom.core.startup.TableSchemaSyncInitializer;
import com.openloom.core.strategy.AESEncryptionStrategy;
import com.openloom.core.strategy.FieldTokenEncryptionStrategy;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.plugin.IPluginService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.service.impl.lock.LocalLockSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.AppContext;
import org.noear.solon.core.Plugin;
import org.noear.solon.core.event.AppBeanLoadEndEvent;
import org.noear.solon.core.event.AppLoadEndEvent;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.quartz.JobManager;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

/**
 * 插件的启动类
 */
@XSlf4j
public class CorePlugin implements Plugin {
    AppContext appContext;

    @Override
    public void start(AppContext context) throws Throwable {
        log.info("OpenloomCorePlugin: starting...");
        var app = Solon.app();
        // 配置EasyQuery
        app.onEvent(EasyQueryBuilderConfiguration.class, e -> {
            // 全局设置默认的值过滤器
            e.replaceService(ValueFilterFactory.class, NotNullOrEmptyValueFilterFactory.class);
            // 对象映射DTO规则指定为COLUMN_ONLY，详见https://www.easy-query.com/easy-query-doc/framework/mapping-rule.html
            e.replaceService(EntityMappingRule.class, ColumnEntityMappingRule.class);
            // 将数据连接的name通过IDataSourceName传入，以便jdbc执行监听器中可以知晓当前sql使用的连接名称
            e.replaceService(DataSourceName.class, new DataSourceName(e.getName()));
            // 使用自定义线程池替换默认的分片线程池
            e.replaceService(ShardingExecutorService.class, ThreadUtils::getThreadPool);
            // 使用自定义jdbc执行监听器替换默认的
            e.replaceService(JdbcExecutorListener.class, EasyQueryJdbcExecutorListener.class);
            // 使用自定义的实体表达式执行器替换默认的，主要用于对只读登录类型的用户进行权限控制（不允许增、删、改）
            e.replaceService(EntityExpressionExecutor.class, EasyQueryEntityExpressionExecutor.class);
            // 添加策略配置
            e.replaceServiceFactory(QueryConfiguration.class, s -> {
                QueryConfiguration queryConfiguration = new QueryConfiguration(s.getService(EasyQueryOption.class)
                        , s.getService(SQLKeyword.class)
                        , s.getService(NameConversion.class)
                        , s.getService(EasyTimeJobManager.class)
                );
                // 用自己的拦截器替换系统默认的
                queryConfiguration.applyInterceptor(EasyQueryInterceptor.getInstance());
                // 自定义逻辑删除实现方式
                queryConfiguration.applyLogicDeleteStrategy(EasyQueryLogicDeleteStrategy.getInstance());
                // 枚举转换器
                queryConfiguration.applyValueConverter(EasyQueryEnumStringConverter.getInstance());
                queryConfiguration.applyValueConverter(EasyQueryEnumNumberConverter.getInstance());
                // json转换器
                queryConfiguration.applyValueConverter(EasyQueryJsonConverter.getInstance());
                // 列加密策略，不支持like查询加密的列
                queryConfiguration.applyEncryptionStrategy(AESEncryptionStrategy.getInstance());
                // 列加密策略，字符级 token 密文（支持任意长度 like 查询；动态业务表 Map 路径由 FieldEncryptor 收口同源算法）
                queryConfiguration.applyEncryptionStrategy(FieldTokenEncryptionStrategy.getInstance());
                return queryConfiguration;
            });
        });
        appContext = context;
        // 注册自定义注解的拦截操作，要使得注解生效，其所在的类必须是托管类，而不是自己new的
        // 给@Inject增加注入EasyQuery实例的功能
        context.beanInjectorAdd(Inject.class, EasyEntityQuery.class, new EasyQueryBeanInjector());
        // 自动给@Lock注解的函数执行前加锁，执行后释放锁
        // 使用@Lock而不是synchronized的好处1是将来系统若要改成集群时，锁这块不用改了，修改@Lock拦截器的实现即可
        // （虚拟线程在synchronized内阻塞会pin载体线程的问题自JDK24的JEP 491起已消除，不作为选型理由）
        context.beanInterceptorAdd(Lock.class, new LockInterceptor());
        // 自动给@DbLock注解的函数在事务内加数据库行锁（同主库强一致互斥场景），索引0位于@Transaction(120)外层
        context.beanInterceptorAdd(DbLock.class, new DbLockInterceptor());
        context.beanInterceptorAdd(SuperAdmin.class, new SuperAdminInterceptor());
        context.beanInterceptorAdd(Admin.class, new AdminInterceptor());
        // 自建缓存注解拦截，索引与 Solon 原缓存拦截器保持一致：移除/更新在外层，读取在内层
        context.beanInterceptorAdd(CacheRemove.class, new CacheRemoveInterceptor(), 110);
        context.beanInterceptorAdd(CachePut.class, new CachePutInterceptor(), 110);
        context.beanInterceptorAdd(Cache.class, new CacheInterceptor(), 111);
        // 扫描自己的组件，要放在aop注册的后面
        appContext.beanScan(CorePlugin.class);
        // 数据流引擎已独立为 core-dataflow-engine 模块（com.openloom.dataflow 包），需单独扫描
        appContext.beanScan("com.openloom.dataflow");
        // 供其他模块插件断言启动顺序：注入器已注册、组件已扫描
        context.wrapAndPut(CorePluginStarted.class, new CorePluginStarted());
        // 表结构同步统一在 bean 扫描完成、所有 @Init 执行之前进行
        app.onEvent(AppBeanLoadEndEvent.class, e -> {
            // 默认数据源与日志库连接池并行物理首连，与建表同步/后续 @Init 重叠
            StartupWarmup.warmDataSources();
            // 种子导入早于所有 @Init，插入无显式ID的种子行需要生成雪花ID，集群模式须先完成机器ID分配
            var workerInitializer = e.context().getBean(IdWorkerInitializer.class);
            if (workerInitializer != null) {
                workerInitializer.ensureInitialized();
            }
            TableSchemaSyncInitializer.syncAll(e.context());
            // 表结构同步完成后、@Init 之前导入初始化种子数据（默认关闭）
            SeedDataInitializer.seed(e.context());
            // 种子导入后补齐缺失的数据库视图（如 v_all_user）：仅补「曾同步过但物理视图缺失」的视图模型
            BizDesignDbViewStartupInitializer.syncMissingViews(e.context());
        });
        // 插件按期望态恢复：必须在 @Init（存储根目录热配置）之后执行，失败不影响宿主启动
        app.onEvent(AppLoadEndEvent.class, e -> {
            try {
                Solon.context().getBean(IPluginService.class).restoreOnStartup();
            } catch (Throwable ex) {
                log.error("插件启动恢复入口异常（不影响宿主启动）", ex);
            }
        });
        IJobManager jobManager = JobManager.getInstance();
        // 增加定时任务
        if (!jobManager.jobExists(JobName.CLEAR_LOCK_KEY_CACHE)) {
            jobManager.jobAdd(JobName.CLEAR_LOCK_KEY_CACHE,
                    new ScheduledAnno().name(JobName.CLEAR_LOCK_KEY_CACHE).cron("0 0 1 * * ?").enable(true).zone("Asia/Shanghai"),
                    _ -> {
                        // 假如以某业务单据的ID为key加锁则长期运行后会导致LockUtils中的map非常大，需要定期清理
                        LocalLockSupport.clearExpiredData();
                    });
        }
        // 清理已到期的文件（导出、转储等一次性产物）：所有节点注册，是否执行由协调层按 LEADER_ONLY 认领决定
        if (!jobManager.jobExists(JobName.CLEAR_EXPIRED_FILE)) {
            jobManager.jobAdd(JobName.CLEAR_EXPIRED_FILE,
                    new ScheduledAnno().name(JobName.CLEAR_EXPIRED_FILE).cron("0 0 * * * ?").enable(true).zone("Asia/Shanghai"),
                    _ -> Solon.context().getBean(IFileService.class).deleteExpiredFiles());
        }
        // 清理插件失效版本文件：文件在各节点本地盘，每个节点都要清理自己的目录，不能只由主节点执行
        if (!jobManager.jobExists(JobName.PLUGIN_FILE_CLEANUP)) {
            jobManager.jobAdd(JobName.PLUGIN_FILE_CLEANUP,
                    new ScheduledAnno().name(JobName.PLUGIN_FILE_CLEANUP).cron("0 20 3 * * ?").enable(true).zone("Asia/Shanghai"),
                    _ -> Solon.context().getBean(IPluginService.class).cleanupFiles());
        }
        log.info("OpenloomCorePlugin: start completed");
    }

    @Override
    public void preStop() {
        IdUtils.stop();
        var workerInitializer = Solon.context().getBean(com.openloom.core.service.impl.id.IdWorkerInitializer.class);
        if (workerInitializer != null) {
            workerInitializer.release();
        }
        var dynamicDataSourceService = Solon.context().getBean(com.openloom.core.service.impl.dydatasource.DynamicDataSourceService.class);
        if (dynamicDataSourceService != null) {
            dynamicDataSourceService.closeAll();
        }
    }
}
