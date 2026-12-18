package com.openloom.core.service.impl.dydatasource;

import com.easy.query.solon.integration.CommonConstant;
import com.easy.query.solon.integration.option.DatabaseEnum;
import com.easy.query.solon.integration.DbManager;
import com.easy.query.solon.integration.SolonEasyQueryProperties;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.*;
import com.openloom.common.annotation.Lock;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.domain.common.LockType;
import com.openloom.core.constant.JobName;
import com.openloom.core.domain.dydatasource.SysDataSourceSimpleDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigEntity;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceDTO;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceEntity;
import com.openloom.core.domain.dydatasource.SysJdbcDriverEntity;
import com.openloom.core.domain.dydatasource.SysJdbcDriverFileEntity;
import com.openloom.core.domain.dydatasource.proxy.SysDynamicDataSourceEntityProxy;
import com.openloom.core.domain.event.Message;
import com.openloom.core.event.DynamicDataSourceEvent;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.dydatasource.IDynamicDataSourceService;
import com.openloom.core.service.dydatasource.IJdbcDriverService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.utils.ClusterUtils;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.BeanWrap;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import javax.sql.DataSource;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

@Component
@Valid
@XSlf4j
public class DynamicDataSourceService extends BaseService<SysDynamicDataSourceEntity, SysDynamicDataSourceEntityProxy> implements IDynamicDataSourceService, TableSyncProvider, ISeedImportService {
    @Inject
    protected IConfigService configService;
    @Inject
    private IJdbcDriverService jdbcDriverService;
    @Inject
    private JdbcDriverRuntimeRegistry driverRuntimeRegistry;
    @Inject
    protected IEventBusService eventBusService;
    @Inject
    protected IJobManager jobManager;
    @Inject
    private DynamicDataSourceClusterSync clusterSync;

    /**
     * 本节点受管动态数据源运行态：以数据库期望态为唯一真相，运行态只是本节点连接池的投影
     */
    protected record ManagedRuntime(String name, String fingerprint, HikariDataSource dataSource) {
    }

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysDynamicDataSourceConfigEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        return (int) SeedImportSupport.insertBatch(db, rows);
    }
    //系统内置数据源
    protected final Map<String, DataSource> buildInDs = new ConcurrentHashMap<>();
    protected volatile boolean isInited = false;
    protected final String businessName = "动态数据源";
    protected final Map<Long, ManagedRuntime> runtimes = new ConcurrentHashMap<>();
    private final ReentrantLock runtimeLock = new ReentrantLock();

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysDynamicDataSourceEntity.class, SysDynamicDataSourceConfigEntity.class,
            SysJdbcDriverEntity.class, SysJdbcDriverFileEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    /**
     * 启动时收集内置数据源、按数据库期望态恢复本节点动态数据源运行态；
     * 集群模式下额外订阅变更事件并注册周期对账兜底
     */
    @Init
    public void init() {
        if (ClusterUtils.isClusterMode()) {
            eventBusService.subscribe(DynamicDataSourceEvent.class, this::onDataSourceEvent);
        }
        ensureReconcileJob();
        ThreadUtils.run(() -> {
            try {
                runtimeLock.lock();
                try {
                    collectBuildInDs();
                } finally {
                    runtimeLock.unlock();
                }
                isInited = true;
                reconcileAllLocal();
                configService.reloadCache();
            } catch (Throwable e) {
                log.error("初始化数据源失败", e);
            }
        });
    }

    /**
     * 收集当前已创建的连接池作为内置数据源，并预热候选数据源连接
     */
    private void collectBuildInDs() {
        var beans = Solon.context().getBeansMapOfType(DataSource.class);
        var defaultWrap = Solon.context().getWrap(DataSource.class);
        if (beans != null) {
            buildInDs.putAll(beans);
            beans.forEach((key, ds) -> {
                //不是默认数据源则尝试获取一下连接
                if (defaultWrap == null || defaultWrap.name().equals(key)) {
                    try {
                        var conn = ds.getConnection();
                        if (conn != null && !conn.isClosed()) {
                            conn.close();
                        }
                    } catch (Throwable e) {
                        log.error("尝试从数据源[{}]获取连接失败", key, e);
                    }
                }
            });
        }
    }

    /**
     * 集群模式下注册动态数据源运行态周期对账任务（仅兜底事件丢失，单机不注册）
     */
    private void ensureReconcileJob() {
        if (!ClusterUtils.isClusterMode() || jobManager == null) {
            return;
        }
        if (jobManager.jobExists(JobName.DYNAMIC_DATASOURCE_RECONCILE)) {
            return;
        }
        long seconds = Math.max(1L, Solon.cfg().getLong(ConfigKey.CLUSTER_DYNAMIC_DATASOURCE_RECONCILE_SECONDS, 60L));
        var scheduled = new ScheduledAnno()
                .name(JobName.DYNAMIC_DATASOURCE_RECONCILE)
                .fixedRate(seconds * 1000L)
                .enable(true);
        jobManager.jobAdd(JobName.DYNAMIC_DATASOURCE_RECONCILE, scheduled, _ -> reconcileAllLocal());
        log.info("动态数据源运行态对账任务已注册：周期[{}s]", seconds);
    }

    void onDataSourceEvent(Message<DynamicDataSourceEvent> message) {
        if (message == null || message.data() == null) {
            return;
        }
        if (message.nodeId() == IdUtils.getWorkerId()) {
            return;
        }
        Long id = message.data().id();
        if (id != null) {
            reconcileId(id);
        }
    }

    /**
     * 查询数据源列表，包含系统内置数据源
     */
    @Override
    @Lock(value = LockKey.DY_DS_EDIT, name = businessName, type = LockType.READ)
    @SuperAdmin
    public List<SysDynamicDataSourceDTO> getList() {
        //最终返回的结果
        var result = new ArrayList<SysDynamicDataSourceDTO>();
        var defaultWrap = Solon.context().getWrap(DataSource.class);
        //类型配置：同一方言可对应多个类型（如 SAP HANA 借用 ORACLE、PI 借用 SQL92），展示名以配置行为准
        var configs = db.queryable(SysDynamicDataSourceConfigEntity.class).toList();
        //遍历内置数据源并转成DTO
        for (var key : buildInDs.keySet()) {
            SysDynamicDataSourceDTO dto = new SysDynamicDataSourceDTO();
            var bean = (HikariDataSource) buildInDs.get(key);
            var hikariPoolMXBean = bean.getHikariPoolMXBean();
            dto.setDefaults(defaultWrap != null && defaultWrap.name().equals(key));
            dto.setName(key);
            dto.setEnable(true);
            dto.setBuildIn(true);
            dto.setJdbcUrl(bean.getJdbcUrl());
            dto.setUsername(bean.getUsername());
            dto.setDriverClassName(bean.getDriverClassName());
            dto.setMaxPoolSize(bean.getMaximumPoolSize());
            if (hikariPoolMXBean != null) {
                dto.setIdleConnections(hikariPoolMXBean.getIdleConnections());
                dto.setActiveConnections(hikariPoolMXBean.getActiveConnections());
                dto.setTotalConnections(hikariPoolMXBean.getTotalConnections());
                dto.setThreadsAwaitingConnection(hikariPoolMXBean.getThreadsAwaitingConnection());
            }
            var bw = Solon.context().getWrap(key);
            if (bw != null && bw.raw() instanceof DataSource) {
                var dsProps = bw.context().cfg().getProp(CommonConstant.TAG + "." + bw.name());
                if (dsProps != null) {
                    var solonEasyQueryProperties = new SolonEasyQueryProperties(dsProps);
                    dto.setDbType(solonEasyQueryProperties.getDatabase());
                    dto.setDeleteThrow(solonEasyQueryProperties.getDeleteThrow());
                    dto.setNameConversion(solonEasyQueryProperties.getNameConversion());
                    dto.setResultSizeLimit(((Long) solonEasyQueryProperties.getResultSizeLimit()).intValue());
                }
                var solonDsProps = bw.context().cfg().getProp("solon.dataSources." + bw.name());
                dto.setUntransaction(solonDsProps.getBool("untransaction", false));
            }
            if (dto.getUntransaction() == null) {
                dto.setUntransaction(false);
            }
            dto.setDbTypeName(resolveDbTypeName(configs, null, dto.getDbType(), dto.getDriverClassName()));
            result.add(dto);
        }
        //查询数据库中的数据源
        var dsList = queryList();
        var driverNames = jdbcDriverService.getNamesByIds(dsList.stream()
                .map(SysDynamicDataSourceEntity::getDriverId).filter(Objects::nonNull).toList());
        //遍历数据源并尝试通过bean来检查状态是否与数据库中的一致，不一致则更新数据库
        for (var ds : dsList) {
            var dto = ds.toDTO();
            if (ds.getDriverId() != null) {
                dto.setDriverName(driverNames.get(ds.getDriverId()));
            }
            dto.setDbTypeName(resolveDbTypeName(configs, ds.getConfigId(), dto.getDbType(), dto.getDriverClassName()));
            //根据数据库中的连接名尝试获取bean
            var bean = BeanUtils.getBean(dto.getName());
            //如果bean存在，则尝试获取bean中的数据库连接信息
            if (bean instanceof HikariDataSource hds) {
                var hikariPoolMXBean = hds.getHikariPoolMXBean();
                dto.setIdleConnections(hikariPoolMXBean == null ? 0 : hikariPoolMXBean.getIdleConnections());
                dto.setActiveConnections(hikariPoolMXBean == null ? 0 : hikariPoolMXBean.getActiveConnections());
                dto.setTotalConnections(hikariPoolMXBean == null ? 0 : hikariPoolMXBean.getTotalConnections());
                dto.setThreadsAwaitingConnection(hikariPoolMXBean == null ? 0 : hikariPoolMXBean.getThreadsAwaitingConnection());
            }
            result.add(dto);
        }
        return result;
    }

    private static String resolveDbTypeName(List<SysDynamicDataSourceConfigEntity> configs, Long configId,
                                            DatabaseEnum dbType, String driverClassName) {
        return DynamicDataSourceSupport.resolveDbTypeName(configs, configId, dbType, driverClassName);
    }

    /**
     * 查询数据源精简清单，包含系统内置数据源
     * <p>与 {@link #getList()} 不同：不读取也不返回连接串、账号与连接池指标，
     * 且不限制超管身份，供模块内部做数据源选择与授权配置使用。</p>
     */
    @Override
    @Lock(value = LockKey.DY_DS_EDIT, name = businessName, type = LockType.READ)
    public List<SysDataSourceSimpleDTO> getSimpleList() {
        var result = new ArrayList<SysDataSourceSimpleDTO>();
        var configs = db.queryable(SysDynamicDataSourceConfigEntity.class).toList();
        var defaultWrap = Solon.context().getWrap(DataSource.class);
        //遍历内置数据源并转成精简DTO
        for (var key : buildInDs.keySet()) {
            var dto = new SysDataSourceSimpleDTO();
            dto.setName(key);
            dto.setEnable(true);
            dto.setBuildIn(true);
            dto.setDefaults(defaultWrap != null && defaultWrap.name().equals(key));
            var bw = Solon.context().getWrap(key);
            if (bw != null && bw.raw() instanceof DataSource) {
                var dsProps = bw.context().cfg().getProp(CommonConstant.TAG + "." + bw.name());
                if (dsProps != null) {
                    dto.setDbType(new SolonEasyQueryProperties(dsProps).getDatabase());
                }
            }
            dto.setDbTypeName(resolveDbTypeName(configs, null, dto.getDbType(), null));
            result.add(dto);
        }
        //查询数据库中的数据源
        for (var ds : queryList()) {
            var dto = new SysDataSourceSimpleDTO();
            dto.setId(ds.getId());
            dto.setName(ds.getName());
            dto.setDbType(ds.getDbType());
            dto.setDbTypeName(resolveDbTypeName(configs, ds.getConfigId(), ds.getDbType(), ds.getDriverClassName()));
            dto.setEnable(ds.getEnable());
            dto.setBuildIn(false);
            dto.setDefaults(false);
            result.add(dto);
        }
        return result;
    }

    /**
     * 新增动态数据源
     */
    @Override
    @Lock(value = LockKey.DY_DS_EDIT, name = businessName, type = LockType.WRITE)
    @SuperAdmin
    public void add(@Validated SysDynamicDataSourceDTO dto) {
        AuthSupport.checkReadOnlyLoginType();
        applyDriverSelection(dto, null);
        var entity = dto.toEntity();
        runtimeLock.lock();
        try {
            if (query(ds -> ds.name().eq(dto.getName())).any() || BeanUtils.getBean(dto.getName()) != null) {
                throw new ArgumentException("数据源名称已存在");
            }
            //先落库再建池：建池失败按主键回滚记录，避免「库里没有记录却挂着连接池」的游离状态
            insert(entity);
            //仅在启用状态下创建连接池，禁用状态不建池
            if (Boolean.TRUE.equals(dto.getEnable())) {
                try {
                    startLocal(entity);
                } catch (RuntimeException | Error e) {
                    rollbackAdd(entity);
                    throw e;
                }
            }
        } finally {
            runtimeLock.unlock();
        }
        if (Boolean.TRUE.equals(dto.getEnable()) && clusterSync != null) {
            var failures = clusterSync.prepareOthers(entity.getId());
            if (!failures.isEmpty()) {
                rollbackAdd(entity);
                clusterSync.rollbackOthers(entity.getId());
                publishEvent(BusinessType.DELETE, entity.getId());
                throw new BusinessException("数据源[" + entity.getName() + "]在其他节点初始化失败，已整体回滚："
                        + String.join("；", failures));
            }
        }
        publishEvent(BusinessType.ADD, entity.getId());
    }

    @Override
    public void prepareLocal(Long id) {
        getDataSource(id);
    }

    @Override
    public void rollbackLocal(Long id) {
        if (id == null) {
            return;
        }
        runtimeLock.lock();
        try {
            stopLocalById(id, null);
        } finally {
            runtimeLock.unlock();
        }
    }

    /**
     * 新增建池失败的回滚：先按停用口径注销已注册的 Bean 与 easy-query 上下文，再删除刚落库的记录
     * <p>回滚自身失败只记日志：调用方要拿到的是建池失败的真实原因，不能被回滚异常覆盖</p>
     *
     * @param entity 已落库的数据源实体
     */
    private void rollbackAdd(SysDynamicDataSourceEntity entity) {
        runtimeLock.lock();
        try {
            try {
                //只清理本节点运行态，不写数据库状态
                stopLocalById(entity.getId(), entity.getName());
            } catch (Throwable e) {
                log.error("回滚数据源[{}]的连接池失败", entity.getName(), e);
            }
            try {
                if (entity.getId() != null) {
                    deleteById(entity.getId());
                } else {
                    //主键未被拦截器回填（极端情况）时按名称删除：名称在新增前已校验过唯一
                    delete(ds -> ds.name().eq(entity.getName()));
                }
            } catch (Throwable e) {
                log.error("回滚数据源[{}]的记录失败", entity.getName(), e);
            }
        } finally {
            runtimeLock.unlock();
        }
    }

    /**
     * 更新动态数据源
     */
    @Override
    @Lock(value = LockKey.DY_DS_EDIT, name = businessName, type = LockType.WRITE)
    @SuperAdmin
    public void update(@Validated SysDynamicDataSourceDTO dto) {
        AuthSupport.checkReadOnlyLoginType();
        AssertUtils.notNull(dto.getId(), "id不能为空");
        var dbEntity = queryById(dto.getId());
        AssertUtils.notNull(dbEntity, "数据源id[" + dto.getId() + "]不存在");
        if (!dbEntity.getName().equals(dto.getName())) {//改了数据源名称
            if (query(ds -> {
                ds.name().eq(dto.getName());
                ds.id().ne(dto.getId());
            }).any() || BeanUtils.getBean(dto.getName()) != null) {
                throw new ArgumentException("数据源名称" + dto.getName() + "已存在");
            }
        }
        applyDriverSelection(dto, dbEntity);
        runtimeLock.lock();
        try {
            var oldDS = BeanUtils.getBean(dbEntity.getName());
            if (oldDS instanceof HikariDataSource hds) {
                var hikariPoolMXBean = hds.getHikariPoolMXBean();
                if (hikariPoolMXBean != null) {
                    var activeConnections = hikariPoolMXBean.getActiveConnections();
                    if (activeConnections > 0) {
                        throw new NotAllowedException(StringUtils.format("数据源[{}]有[{}]个活动连接，请等待这些活动连接执行完成后再操作", dbEntity.getName(), activeConnections));
                    }
                }
            }
            //目标为启用时先按新配置建好连接池并校验连通性：校验失败时运行态与库记录都保持原样，不会出现「旧池已停、新配置却连不上」
            var newPool = Boolean.TRUE.equals(dto.getEnable()) ? createCheckedDataSource(dto, dbEntity) : null;
            try {
                //先落库：落库失败时旧的连接池仍在运行，不会出现不可用窗口
                updatable(dto.toEntity()).setIgnoreColumns(StringUtils.isEmpty(dto.getPassword()), ds -> ds.password()).executeRows();
                //同名 Bean 无法与旧池临时并存，切换运行态只能先停旧池再注册新池（新池已在上一步校验过连通性）
                stopLocalById(dbEntity.getId(), dbEntity.getName());
                if (newPool != null) {
                    //仅更新本地运行态，启动失败不回写数据库状态（其他节点仍可提供服务，本节点由对账/懒拉起恢复）
                    var updated = query().configure(c -> c.setPrintSQL(false)).whereById(dto.getId()).firstOrNull();
                    if (updated != null) {
                        var started = newPool;
                        newPool = null;
                        startLocal(updated, started);
                    }
                }
            } finally {
                //除成功交接给 Bean 容器外的所有路径都要关闭新池，避免残留连接
                if (newPool != null) {
                    newPool.close();
                }
            }
        } finally {
            runtimeLock.unlock();
        }
        publishEvent(BusinessType.UPDATE, dto.getId());
    }

    /**
     * 按待更新的配置构建新连接池并做一次取连接校验（只建池、不改任何运行态）
     * <p>密码为空表示沿用库里的旧密码，与更新语句忽略密码列的口径保持一致；
     * 校验失败时关闭连接池并抛出，调用方不会留下残余连接</p>
     *
     * @param dto      更新入参
     * @param dbEntity 库中的原实体（取旧密码用）
     * @return 已校验可用、尚未注册为 Bean 的新连接池
     * @throws ArgumentException 新配置无法取到连接时抛出
     */
    private HikariDataSource createCheckedDataSource(SysDynamicDataSourceDTO dto, SysDynamicDataSourceEntity dbEntity) {
        var entity = dto.toEntity();
        if (StringUtils.isEmpty(entity.getPassword())) {
            entity.setPassword(dbEntity.getPassword());
        }
        var ds = getHikariDataSource(entity);
        try (var conn = ds.getConnection()) {
            //创建 HikariDataSource 不会主动连库，取到一次连接才能证明新配置可用（与 start 内部校验同口径）
            if (conn.isClosed()) {
                throw new IllegalStateException("连接已关闭");
            }
        } catch (Exception e) {
            ds.close();
            throw new ArgumentException("数据源[" + entity.getName() + "]新配置连接校验失败：" + e.getMessage());
        }
        return ds;
    }

    /**
     * 启动指定的数据源
     */
    @Override
    @Lock(value = LockKey.DY_DS_EDIT, name = businessName, type = LockType.WRITE)
    @SuperAdmin
    public void start(@NotNull(message = "id不能为空") Long id) {
        AuthSupport.checkReadOnlyLoginType();
        AssertUtils.notNull(id, "id不能为空");
        runtimeLock.lock();
        try {
            //初始化过程中不打印SQL
            var dsEntity = query().configure(c -> c.setPrintSQL(isInited)).whereById(id).firstOrNull();
            AssertUtils.notNull(dsEntity, "ID[" + id + "]对应数据源不存在");
            var bean = BeanUtils.getBean(dsEntity.getName());
            //系统中已存在同名的bean
            if (bean != null) {
                if (bean instanceof HikariDataSource ds) {
                    //jdbcUrl、username、驱动有一项不一样则认为不是一个数据源，抛出异常，如果一样则只更新数据库中的数据源状态
                    boolean same = Objects.equals(ds.getJdbcUrl(), dsEntity.getJdbcUrl())
                            && Objects.equals(ds.getUsername(), dsEntity.getUsername())
                            && sameDriver(ds, dsEntity);
                    if (!same) {
                        throw new ArgumentException("数据源名称" + dsEntity.getName() + "已被占用");
                    }
                    //同名同配置的已有连接池登记进运行态表，便于后续对账
                    runtimes.putIfAbsent(id, new ManagedRuntime(dsEntity.getName(), fingerprint(dsEntity), ds));
                } else {
                    throw new ArgumentException("bean名称" + dsEntity.getName() + "已被占用");
                }
            } else {
                startLocal(dsEntity);
            }
            if (!Boolean.TRUE.equals(dsEntity.getEnable())) {
                updatable(ds -> ds.id().eq(id)).setColumns(ds -> ds.enable().set(true)).executeRows();
            }
        } finally {
            runtimeLock.unlock();
        }
        publishEvent(BusinessType.UPDATE, id);
    }

    @Override
    @Lock(value = LockKey.DY_DS_EDIT, name = businessName, type = LockType.WRITE)
    @SuperAdmin
    public void stop(Long id) {
        AuthSupport.checkReadOnlyLoginType();
        AssertUtils.notNull(id, "id不能为空");
        runtimeLock.lock();
        try {
            var dsEntity = query().configure(c -> c.setPrintSQL(false)).whereById(id).firstOrNull();
            AssertUtils.notNull(dsEntity, "ID[" + id + "]对应数据源不存在");
            stopLocalById(dsEntity.getId(), dsEntity.getName());
            if (Boolean.TRUE.equals(dsEntity.getEnable())) {
                updatable(ds -> ds.id().eq(id)).setColumns(ds -> ds.enable().set(false)).executeRows();
            }
        } finally {
            runtimeLock.unlock();
        }
        publishEvent(BusinessType.UPDATE, id);
    }

    @Override
    @Lock(value = LockKey.DY_DS_EDIT, name = businessName, type = LockType.WRITE)
    @SuperAdmin
    public void delete(Long id) {
        AssertUtils.notNull(id, "id不能为空");
        runtimeLock.lock();
        try {
            var dsEntity = query().configure(c -> c.setPrintSQL(false)).whereById(id).firstOrNull();
            AssertUtils.notNull(dsEntity, "ID[" + id + "]对应数据源不存在");
            stopLocalById(dsEntity.getId(), dsEntity.getName());
            deleteById(id);
        } finally {
            runtimeLock.unlock();
        }
        publishEvent(BusinessType.DELETE, id);
    }

    @Override
    @SuperAdmin
    public List<SysDynamicDataSourceConfigDTO> getDataSourceConfigs() {
        var list = db.queryable(SysDynamicDataSourceConfigEntity.class).select(SysDynamicDataSourceConfigDTO.class).toList();
        var driverOptions = jdbcDriverService.getEnabledOptionsByConfigIds(list.stream()
                .map(SysDynamicDataSourceConfigDTO::getId).filter(Objects::nonNull).toList());
        List<SysDynamicDataSourceConfigDTO> result = new ArrayList<>();
        //内置驱动可加载、或该类型下存在启用的自定义驱动时，类型才进入下拉
        list.forEach(dto -> {
            boolean builtIn = builtInDriverAvailable(dto.getDriverClassName());
            var drivers = driverOptions.getOrDefault(dto.getId(), List.of());
            if (builtIn || !drivers.isEmpty()) {
                dto.setBuiltInDriverAvailable(builtIn);
                dto.setDrivers(drivers);
                result.add(dto);
            }
        });
        return result;
    }

    private static boolean builtInDriverAvailable(String driverClassName) {
        return DynamicDataSourceSupport.builtInDriverAvailable(driverClassName);
    }

    /**
     * 按ID读取已启用的动态数据源配置：外部只读模型取数前必须先确认数据源存在且可用，
     * 否则读路径会在连接池取连接时抛出难以理解的空指针/连接异常
     *
     * @param id 动态数据源ID
     * @return 数据源配置实体
     * @throws com.openloom.common.exception.ArgumentException 数据源不存在或未启用时抛出
     */
    @Override
    public SysDynamicDataSourceEntity getEnabledById(Long id) {
        AssertUtils.notNull(id, "数据源ID不能为空");
        var entity = query().configure(c -> c.setPrintSQL(false)).whereById(id).firstOrNull();
        AssertUtils.notNull(entity, "ID[" + id + "]对应数据源不存在");
        AssertUtils.isTrue(Boolean.TRUE.equals(entity.getEnable()), "数据源[" + entity.getName() + "]未启用");
        return entity;
    }

    /**
     * 按ID获取已启动的连接池：连接池按数据源名称注册在 Solon 容器中，
     * 未启动（如服务重启后尚未拉起）时给出明确的重新启动提示
     *
     * @param id 动态数据源ID
     * @return 连接池
     * @throws com.openloom.common.exception.ArgumentException 数据源不存在、未启用或连接池不可用时抛出
     */
    @Override
    public DataSource getDataSource(Long id) {
        var entity = getEnabledById(id);
        return ensureLocalRuntime(entity);
    }

    /**
     * 按数据库期望态对账单个数据源的本地运行态：启用且非内置的拉起/核对，停用、删除或内置的关闭
     *
     * @param id 动态数据源ID
     */
    public void reconcileId(Long id) {
        if (id == null) {
            return;
        }
        runtimeLock.lock();
        try {
            SysDynamicDataSourceEntity entity;
            try {
                entity = query().configure(c -> c.setPrintSQL(false)).whereById(id).firstOrNull();
            } catch (Throwable e) {
                log.error("查询动态数据源[{}]失败，跳过本次运行态对账", id, e);
                return;
            }
            if (entity == null || !Boolean.TRUE.equals(entity.getEnable())
                    || StringUtils.isEmpty(entity.getName()) || buildInDs.containsKey(entity.getName())) {
                if (runtimes.containsKey(id)) {
                    stopLocalById(id, entity == null ? null : entity.getName());
                }
                return;
            }
            try {
                reconcileEntityLocked(entity);
            } catch (Throwable e) {
                logRuntimeFailure(entity, e);
            }
        } finally {
            runtimeLock.unlock();
        }
    }

    /**
     * 对本节点全部动态数据源运行态与数据库期望态对账：兜底事件丢失或节点离线期间错过的变更
     */
    public void reconcileAllLocal() {
        runtimeLock.lock();
        try {
            List<SysDynamicDataSourceEntity> rows;
            try {
                rows = query().configure(c -> c.setPrintSQL(false)).toList();
            } catch (Throwable e) {
                log.error("查询动态数据源清单失败，跳过本轮运行态对账", e);
                return;
            }
            Set<Long> expectedIds = new HashSet<>();
            for (var row : rows) {
                if (row.getId() != null && Boolean.TRUE.equals(row.getEnable())
                        && StringUtils.isNotEmpty(row.getName()) && !buildInDs.containsKey(row.getName())) {
                    expectedIds.add(row.getId());
                }
            }
            for (var entry : new ArrayList<>(runtimes.keySet())) {
                if (!expectedIds.contains(entry)) {
                    var rt = runtimes.get(entry);
                    stopLocalById(entry, rt == null ? null : rt.name());
                }
            }
            for (var row : rows) {
                if (expectedIds.contains(row.getId())) {
                    try {
                        reconcileEntityLocked(row);
                    } catch (Throwable e) {
                        logRuntimeFailure(row, e);
                    }
                }
            }
        } finally {
            runtimeLock.unlock();
        }
        pruneDriverRuntimes();
    }

    /**
     * 兜底清理已删除驱动的本地运行时：事件丢失时残留的类加载器在下一轮对账释放（仅集群）
     */
    private void pruneDriverRuntimes() {
        if (driverRuntimeRegistry == null || !ClusterUtils.isClusterMode()) {
            return;
        }
        try {
            Set<Long> existingIds = db.queryable(SysJdbcDriverEntity.class)
                    .configure(c -> c.setPrintSQL(false))
                    .toList()
                    .stream()
                    .map(SysJdbcDriverEntity::getId)
                    .filter(Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
            driverRuntimeRegistry.pruneAbsent(existingIds);
        } catch (Throwable e) {
            log.warn("驱动运行态兜底清理失败（忽略）：{}", rootMessage(e));
        }
    }

    /**
     * 确保数据源在本节点已启动：按最新实体对账本地运行态，失败时给出明确可重试的错误并保留真实原因
     *
     * @param entity 数据库中的最新数据源实体
     * @return 可用的连接池
     */
    protected DataSource ensureLocalRuntime(SysDynamicDataSourceEntity entity) {
        AssertUtils.notNull(entity, "数据源配置不能为空");
        runtimeLock.lock();
        try {
            var existing = runtimes.get(entity.getId());
            if (existing != null && entity.getName().equals(existing.name())
                    && fingerprint(entity).equals(existing.fingerprint())
                    && BeanUtils.getBean(existing.name()) == existing.dataSource()) {
                return existing.dataSource();
            }
            try {
                reconcileEntityLocked(entity);
            } catch (RuntimeException | Error e) {
                throw new ArgumentException("数据源[" + entity.getName() + "]在本节点启动失败："
                        + rootMessage(e) + "，请检查驱动文件、网络或稍后重试", e);
            }
            var rt = runtimes.get(entity.getId());
            var bean = BeanUtils.getBean(entity.getName());
            if (rt == null || bean != rt.dataSource() || !(bean instanceof DataSource ds)) {
                throw new ArgumentException("数据源[" + entity.getName() + "]在本节点启动失败：连接池未就绪，请稍后重试");
            }
            return ds;
        } finally {
            runtimeLock.unlock();
        }
    }

    /**
     * 对齐单个实体与本节点运行态（调用方须持有 runtimeLock）
     * <p>配置指纹与注册的 Bean 均一致时复用；否则关闭旧运行态后按实体重新建池注册。</p>
     *
     * @param entity 数据库中的期望态实体
     */
    protected void reconcileEntityLocked(SysDynamicDataSourceEntity entity) {
        if (entity == null || entity.getId() == null) {
            return;
        }
        String name = entity.getName();
        AssertUtils.notEmpty(name, "数据源名称不能为空");
        if (buildInDs.containsKey(name)) {
            return;
        }
        String fp = fingerprint(entity);
        var existing = runtimes.get(entity.getId());
        var bean = BeanUtils.getBean(name);
        if (existing != null && name.equals(existing.name())
                && fp.equals(existing.fingerprint()) && bean == existing.dataSource()) {
            return;
        }
        if (existing != null) {
            stopLocalById(entity.getId(), existing.name());
            if (!name.equals(existing.name()) && BeanUtils.getBean(name) instanceof HikariDataSource) {
                closeLocal(name);
            }
        } else if (bean instanceof HikariDataSource) {
            //未登记在运行态表中的同名残留连接池先关闭，避免注册新池时泄漏
            closeLocal(name);
        }
        startLocal(entity);
    }

    /**
     * 按实体创建连接池并启动本节点运行态
     *
     * @param dsEntity 动态数据源配置
     */
    protected void startLocal(SysDynamicDataSourceEntity dsEntity) {
        startLocal(dsEntity, getHikariDataSource(dsEntity));
    }

    /**
     * 用已创建的连接池启动本节点运行态
     * <p>连接校验或任一注册步骤失败都会关闭该连接池并清理可能残留的 Bean，不会留下游离连接</p>
     *
     * @param dsEntity 动态数据源配置
     * @param ds       按 dsEntity 创建、尚未注册为 Bean 的 HikariDataSource
     */
    protected void startLocal(SysDynamicDataSourceEntity dsEntity, HikariDataSource ds) {
        try {
            //创建HikariDataSource后其并不会主动去连接数据库，需要手动去获取一次连接，看看配置的是否正确
            try {
                var conn = ds.getConnection();
                if (conn != null && !conn.isClosed()) {
                    conn.close();
                }
            } catch (Exception e) {
                log.error("获取数据源[{}]的连接失败", dsEntity.getName(), e);
                //获取数据库连接失败，将异常抛给前端，大概率是配置的问题，也有较小的几率是网络因素
                throw new ArgumentException(e.getMessage(), e);
            }
            //将数据源对象注入bean中
            BeanWrap beanWrap = Solon.context().wrap(dsEntity.getName(), ds);
            var properties = new Properties();
            properties.setProperty(CommonConstant.TAG + "." + dsEntity.getName() + ".database", dsEntity.getDbType().name());
            properties.setProperty(CommonConstant.TAG + "." + dsEntity.getName() + ".delete-throw", dsEntity.getDeleteThrow().toString());
            properties.setProperty(CommonConstant.TAG + "." + dsEntity.getName() + ".name-conversion", dsEntity.getNameConversion().name().toLowerCase());
            properties.setProperty(CommonConstant.TAG + "." + dsEntity.getName() + ".result-size-limit", dsEntity.getResultSizeLimit().toString());
            beanWrap.context().cfg().loadAdd(properties);// 将EasyQuery相关配置加载到上下文中
            Solon.context().putWrap(dsEntity.getName(), beanWrap);
            runtimes.put(dsEntity.getId(), new ManagedRuntime(dsEntity.getName(), fingerprint(dsEntity), ds));
        } catch (RuntimeException | Error e) {
            //任一步失败都先关闭已创建的连接池，并移除可能已注册的 Bean，避免残留连接
            ds.close();
            cleanupWrapQuietly(dsEntity.getName(), ds);
            throw e;
        }
    }

    /**
     * 关闭本节点指定数据源的运行态（调用方须持有 runtimeLock）：不写数据库状态
     *
     * @param id           数据源ID，用于从运行态表移除
     * @param fallbackName 运行态表中缺失时的名称兜底
     */
    protected void stopLocalById(Long id, String fallbackName) {
        var removed = id == null ? null : runtimes.remove(id);
        String name = removed != null ? removed.name() : fallbackName;
        if (StringUtils.isEmpty(name) || buildInDs.containsKey(name)) {
            return;
        }
        closeLocal(name);
    }

    /**
     * 关闭指定名称的动态数据源连接池并移除 Bean 与 easy-query 上下文
     */
    private void closeLocal(String name) {
        try {
            var bean = BeanUtils.getBean(name);
            if (bean instanceof HikariDataSource ds) {
                ds.close();
                Solon.context().removeWrap(name);
            }
            DbManager.removeByName(name);
        } catch (Throwable e) {
            log.error("关闭数据源[{}]失败", name, e);
        }
    }

    private void cleanupWrapQuietly(String name, HikariDataSource ds) {
        try {
            if (BeanUtils.getBean(name) == ds) {
                Solon.context().removeWrap(name);
            }
        } catch (Throwable ignored) {
            //清理残余 Bean 失败不覆盖原始异常
        }
    }

    private void publishEvent(BusinessType type, Long id) {
        if (id == null || eventBusService == null) {
            return;
        }
        afterTranCommit(() -> eventBusService.publishAsync(new DynamicDataSourceEvent(type, id)));
    }

    private void logRuntimeFailure(SysDynamicDataSourceEntity entity, Throwable e) {
        log.error("数据源[{}]本地运行态对账失败（数据库状态保持不变）：{}", entity.getName(), rootMessage(e), e);
    }

    static String fingerprint(SysDynamicDataSourceEntity entity) {
        return DynamicDataSourceSupport.fingerprint(entity);
    }

    private static String rootMessage(Throwable e) {
        Throwable current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return StringUtils.isNotEmpty(message) ? message : current.getClass().getSimpleName();
    }

    /**
     * 关闭全部动态数据源连接池（应用停止时调用，避免连接残留）
     */
    public void closeAll() {
        runtimeLock.lock();
        try {
            for (var entry : new ArrayList<>(runtimes.entrySet())) {
                stopLocalById(entry.getKey(), entry.getValue().name());
            }
            try {
                for (var entity : query().configure(c -> c.setPrintSQL(false)).toList()) {
                    if (buildInDs.containsKey(entity.getName())) {
                        continue;
                    }
                    try {
                        var bean = BeanUtils.getBean(entity.getName());
                        if (bean instanceof HikariDataSource) {
                            closeLocal(entity.getName());
                        } else {
                            DbManager.removeByName(entity.getName());
                        }
                    } catch (Throwable e) {
                        log.error("关闭数据源[{}]失败", entity.getName(), e);
                    }
                }
            } catch (Throwable e) {
                log.error("关闭动态数据源失败", e);
            }
        } finally {
            runtimeLock.unlock();
        }
    }

    @NotNull
    protected HikariDataSource getHikariDataSource(SysDynamicDataSourceEntity dsEntity) {
        return DynamicDataSourceSupport.createHikari(dsEntity, driverRuntimeRegistry);
    }

    /**
     * 校验并应用自定义驱动选择。
     * <p>驱动必须存在且属于所选数据库类型；换了驱动时还要求启用（未变更驱动时放宽，
     * 避免已停用驱动的既有数据源无法再保存其他配置）。驱动类名一律取驱动记录中的默认类，防止前端伪造。</p>
     *
     * @param dto       数据源入参
     * @param oldEntity 更新前的实体（新增传 null）
     */
    private void applyDriverSelection(SysDynamicDataSourceDTO dto, SysDynamicDataSourceEntity oldEntity) {
        if (dto.getDriverId() == null) {
            return;
        }
        var driver = jdbcDriverService.getById(dto.getDriverId());
        AssertUtils.notNull(driver, "自定义驱动不存在，请刷新后重试");
        boolean changed = oldEntity == null || !Objects.equals(oldEntity.getDriverId(), dto.getDriverId());
        if (changed) {
            AssertUtils.isTrue(Boolean.TRUE.equals(driver.getEnable()), "驱动[" + driver.getName() + "]已停用");
        }
        AssertUtils.isTrue(Objects.equals(driver.getConfigId(), dto.getConfigId()),
                "驱动[" + driver.getName() + "]不属于所选数据库类型");
        dto.setDriverClassName(driver.getDriverClassName());
    }

    private static boolean sameDriver(HikariDataSource hikari, SysDynamicDataSourceEntity entity) {
        return DynamicDataSourceSupport.sameDriver(hikari, entity);
    }

    protected void stop(SysDynamicDataSourceEntity dsEntity) {
        AssertUtils.notNull(dsEntity, "dsEntity不能为空");
        AssertUtils.notNull(dsEntity.getId(), "dsEntity的id不能为空");
        AssertUtils.notEmpty(dsEntity.getName(), "dsEntity的name不能为空");
        AssertUtils.isTrue(!buildInDs.containsKey(dsEntity.getName()), "内置数据源不能停用");
        stopLocalById(dsEntity.getId(), dsEntity.getName());
    }
}
