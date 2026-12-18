package com.openloom.core.service.impl.schema;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.domain.log.SysOpLogEntity;
import com.openloom.core.domain.schema.SchemaBizModelDiffDTO;
import com.openloom.core.domain.schema.SchemaDataSourceDiffDTO;
import com.openloom.core.domain.schema.SchemaDiffItemDTO;
import com.openloom.core.domain.schema.SchemaExecuteDTO;
import com.openloom.core.domain.schema.SchemaExecuteResultDTO;
import com.openloom.core.domain.schema.SchemaExecutedItemDTO;
import com.openloom.core.domain.schema.SchemaScanResultDTO;
import com.openloom.core.domain.schema.SchemaSkippedItemDTO;
import com.openloom.core.domain.schema.SchemaTableDiffDTO;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.impl.log.LogService;
import com.openloom.core.service.log.ILogTableProvider;
import com.openloom.core.service.schema.ISchemaSyncService;
import com.openloom.core.kernel.dynamicTable.TableSyncTableCollector;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.service.impl.schema.DynamicTableFacade.EntityDiff;
import com.openloom.core.service.impl.schema.DynamicTableFacade.EntityDiffItem;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * 平台表结构差异扫描与确认执行服务
 * <p>表清单与启动同步同源（{@link TableSyncTableCollector#collectSyncTables} + {@link LogService#SYNC_TABLES}），
 * 差异检查复用 {@link DynamicTableFacade#inspectEntity}，SQL 全部由引擎侧生成，本节只在确认后逐条执行</p>
 */
@XSlf4j
@Component
@Valid
public class SchemaSyncService implements ISchemaSyncService {

    /**
     * 主库数据源标识
     */
    private static final String DS_MASTER = "master";
    /**
     * 日志库数据源标识
     */
    private static final String DS_LOG = "log";
    /**
     * 扫描时间展示格式
     */
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Inject
    protected EasyEntityQuery db;
    @Inject
    protected LogService logService;
    @Inject
    protected IBizDataService bizDataService;

    @Override
    public SchemaScanResultDTO scan() {
        long start = System.currentTimeMillis();
        var result = new SchemaScanResultDTO();
        var dataSources = new ArrayList<SchemaDataSourceDiffDTO>();
        int tableCount = 0;
        int diffTableCount = 0;
        int diffItemCount = 0;
        int destructiveItemCount = 0;
        for (var group : groups()) {
            var ds = new SchemaDataSourceDiffDTO();
            ds.setDsName(group.dsName());
            ds.setDsLabel(group.dsLabel());
            ds.setNotice(group.notice());
            var tables = new ArrayList<SchemaTableDiffDTO>();
            //表注释每组只读一次复用，避免每张表都查一遍系统目录
            var comments = group.tables().isEmpty() ? null : DynamicTableFacade.tableComments(group.query());
            for (var entry : group.tables().entrySet()) {
                tables.add(scanTable(group, entry.getValue(), comments));
            }
            ds.setTables(tables);
            ds.setTableCount(tables.size());
            ds.setDiffTableCount((int) tables.stream().filter(table -> table.getDiffCount() > 0).count());
            dataSources.add(ds);
            tableCount += ds.getTableCount();
            diffTableCount += ds.getDiffTableCount();
            for (var table : tables) {
                diffItemCount += table.getDiffCount();
                destructiveItemCount += table.getDestructiveCount();
            }
        }
        result.setDataSources(dataSources);
        result.setTableCount(tableCount);
        result.setDiffTableCount(diffTableCount);
        result.setDiffItemCount(diffItemCount);
        result.setDestructiveItemCount(destructiveItemCount);
        result.setCostMs(System.currentTimeMillis() - start);
        result.setScannedAt(LocalDateTime.now().format(TIME_FORMAT));
        return result;
    }

    @Override
    public List<SchemaBizModelDiffDTO> bizModels() {
        var models = db.queryable(SysBizDataModelEntity.class)
                .orderBy(model -> model.code().asc())
                .toList();
        //只列业务仍存在的模型：业务已被删除的残留模型无法跳转设计页，所有写入口也会被业务存在性校验拒绝
        var aliveBusinessIds = aliveBusinessIds(models);
        var result = new ArrayList<SchemaBizModelDiffDTO>(models.size());
        for (var model : models) {
            if (!aliveBusinessIds.contains(model.getBusinessId())) {
                continue;
            }
            var dto = new SchemaBizModelDiffDTO();
            dto.setModelId(model.getId());
            dto.setBusinessId(model.getBusinessId());
            dto.setName(model.getName());
            dto.setCode(model.getCode());
            dto.setSourceType(model.getSourceType());
            dto.setSysTable(model.getSysTable());
            try {
                dto.setNeedSync(bizDataService.isModelTableOutdated(model.getId()));
            } catch (RuntimeException e) {
                log.warn("[schemaSync]数据模型[{}]同步状态判定失败：{}", model.getCode(), e.getMessage());
                dto.setNeedSync(false);
            }
            result.add(dto);
        }
        return result;
    }

    /**
     * 取仍存在的业务ID集合：按业务主键判存，逻辑删除的业务视为不存在
     *
     * @param models 数据模型清单
     * @return 存活业务ID集合
     */
    private Set<Long> aliveBusinessIds(List<SysBizDataModelEntity> models) {
        var businessIds = models.stream()
                .map(SysBizDataModelEntity::getBusinessId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        var alive = new HashSet<Long>(businessIds.size());
        if (businessIds.isEmpty()) {
            return alive;
        }
        db.queryable(SysBusinessEntity.class)
                .where(business -> business.id().in(businessIds))
                .select(business -> business.FETCHER.id())
                .toList()
                .forEach(business -> alive.add(business.getId()));
        return alive;
    }

    @Override
    @Lock(value = LockKey.SCHEMA_SYNC_EXECUTE, name = "表结构同步")
    public SchemaExecuteResultDTO execute(SchemaExecuteDTO dto) {
        var group = findGroup(dto.getDsName());
        var entity = findManagedEntity(group, dto.getTableName());
        var comments = DynamicTableFacade.tableComments(group.query());
        var diff = DynamicTableFacade.inspectEntity(group.query(), entity, comments);
        var byKey = new LinkedHashMap<String, EntityDiffItem>();
        for (var item : diff.items()) {
            byKey.put(item.key(), item);
        }
        var skipped = new ArrayList<SchemaSkippedItemDTO>();
        var selected = new ArrayList<EntityDiffItem>();
        var seen = new HashSet<String>();
        for (var key : dto.getItemKeys()) {
            if (StringUtils.isEmpty(key) || !seen.add(key)) {
                continue;
            }
            var item = byKey.get(key);
            if (item == null) {
                skipped.add(skippedItem(key, null, "数据库结构已变化或该项已被修复，需重新扫描"));
                continue;
            }
            if (item.sqls().isEmpty()) {
                skipped.add(skippedItem(key, item.objectName(), "该项没有可执行 SQL（无法核对或方言不支持），需人工处理"));
                continue;
            }
            selected.add(item);
        }
        AssertUtils.isTrue(!selected.isEmpty(), "选中项均已失效或不可执行，请重新扫描");
        var destructive = selected.stream().filter(EntityDiffItem::destructive).toList();
        if (!destructive.isEmpty() && !Boolean.TRUE.equals(dto.getConfirmDestructive())) {
            throw new ArgumentException("选中项包含破坏性变更（删列/删索引/索引重建），确认后才能执行");
        }
        selected.sort(Comparator.comparingInt(SchemaSyncService::executeOrder));
        long start = System.currentTimeMillis();
        var executed = new ArrayList<SchemaExecutedItemDTO>();
        SchemaExecutedItemDTO failed = null;
        var remainingKeys = new ArrayList<String>();
        for (int i = 0; i < selected.size(); i++) {
            var item = selected.get(i);
            if (item.destructive()) {
                log.warn("[schemaSync][DESTRUCTIVE]数据源[{}]表[{}]准备执行破坏性变更：{}",
                        group.dsName(), diff.table(), item.messages());
            }
            for (var sql : item.sqls()) {
                var record = executeOne(group.query(), item, sql);
                executed.add(record);
                if ("FAILED".equals(record.getStatus())) {
                    failed = record;
                    for (int j = i + 1; j < selected.size(); j++) {
                        remainingKeys.add(selected.get(j).key());
                    }
                    break;
                }
                if (item.destructive()) {
                    auditDestructive(group.dsName(), diff.table(), sql);
                }
            }
            if (failed != null) {
                break;
            }
        }
        var result = new SchemaExecuteResultDTO();
        result.setDsName(group.dsName());
        result.setTableName(diff.table());
        result.setExecuted(executed);
        result.setSkipped(skipped);
        result.setFailed(failed);
        result.setRemainingKeys(remainingKeys);
        result.setSuccess(failed == null && remainingKeys.isEmpty());
        result.setCostMs(System.currentTimeMillis() - start);
        return result;
    }

    /**
     * 单表扫描（单表失败不影响其余表：降级为一条带失败说明的空结果）
     *
     * @param group    数据源分组
     * @param entity   实体类
     * @param comments 全库表注释快照，可为 null
     * @return 单表差异
     */
    private SchemaTableDiffDTO scanTable(DsGroup group, Class<?> entity, @Nullable Map<String, String> comments) {
        var tableName = DynamicTableFacade.tableNameOrNull(entity);
        try {
            var diff = DynamicTableFacade.inspectEntity(group.query(), entity, comments);
            return toTableDiff(group.dsName(), entity, diff);
        } catch (RuntimeException e) {
            log.warn("[schemaSync]数据源[{}]实体[{}]表结构扫描失败：{}", group.dsName(), entity.getName(), e.getMessage());
            var dto = new SchemaTableDiffDTO();
            dto.setDsName(group.dsName());
            dto.setTable(tableName == null ? entity.getSimpleName() : tableName);
            dto.setEntityClass(entity.getName());
            dto.setEntityName(entity.getSimpleName());
            dto.setNotices(List.of("表结构扫描失败：" + e.getMessage()));
            dto.setItems(List.of());
            return dto;
        }
    }

    /**
     * 引擎差异结果 → 接口 VO
     *
     * @param dsName 数据源名称
     * @param entity 实体类
     * @param diff   引擎差异结果
     * @return 单表差异 VO
     */
    private SchemaTableDiffDTO toTableDiff(String dsName, Class<?> entity, EntityDiff diff) {
        var dto = new SchemaTableDiffDTO();
        dto.setDsName(dsName);
        dto.setTable(diff.table());
        dto.setEntityClass(entity.getName());
        dto.setEntityName(entity.getSimpleName());
        dto.setTableExists(diff.tableExists());
        dto.setNotices(diff.notices());
        var items = new ArrayList<SchemaDiffItemDTO>(diff.items().size());
        for (var item : diff.items()) {
            items.add(toItem(item));
        }
        dto.setItems(items);
        dto.setDiffCount(items.size());
        dto.setDestructiveCount((int) items.stream().filter(SchemaDiffItemDTO::isDestructive).count());
        return dto;
    }

    /**
     * 引擎差异项 → 接口 VO
     *
     * @param item 引擎差异项
     * @return 接口差异项
     */
    private SchemaDiffItemDTO toItem(EntityDiffItem item) {
        var dto = new SchemaDiffItemDTO();
        dto.setKey(item.key());
        dto.setCategory(item.category().name());
        dto.setKind(item.kind().name());
        dto.setObjectName(item.objectName());
        dto.setDeclared(item.declared());
        dto.setActual(item.actual());
        dto.setMessages(item.messages());
        dto.setSqls(item.sqls());
        dto.setUnverifiedSqls(item.unverifiedSqls());
        dto.setDestructive(item.destructive());
        dto.setExecutable(!item.sqls().isEmpty());
        dto.setHint(item.hint());
        return dto;
    }

    /**
     * 执行单条 DDL 并记录结果（异常不外抛，交由调用方按失败即停处理）
     *
     * @param query 目标数据源
     * @param item  所属差异项
     * @param sql   待执行 SQL
     * @return 单条执行结果
     */
    private SchemaExecutedItemDTO executeOne(EasyEntityQuery query, EntityDiffItem item, String sql) {
        var record = new SchemaExecutedItemDTO();
        record.setKey(item.key());
        record.setCategory(item.category().name());
        record.setObjectName(item.objectName());
        record.setSql(sql);
        long start = System.currentTimeMillis();
        try {
            DynamicTableFacade.executeDdl(query, sql);
            record.setStatus("SUCCESS");
        } catch (RuntimeException e) {
            record.setStatus("FAILED");
            record.setMessage(e.getMessage());
            log.warn("[schemaSync]表[{}]执行DDL失败：{}，SQL：{}", item.objectName(), e.getMessage(), sql);
        }
        record.setCostMs(System.currentTimeMillis() - start);
        return record;
    }

    /**
     * 破坏性变更审计：追加一条 DELETE 类型操作日志（表名 + 实际执行的 DDL）
     *
     * @param dsName 数据源名称
     * @param table  物理表名
     * @param sql    已执行的破坏性 DDL
     */
    private void auditDestructive(String dsName, String table, String sql) {
        try {
            var opLog = new SysOpLogEntity();
            opLog.setId(IdUtils.getId());
            opLog.setTime(LocalDateTime.now());
            opLog.setUrl("/schemaSync/execute");
            opLog.setMethod("POST");
            opLog.setAction("SchemaSyncService.execute");
            opLog.setIp(ContextUtils.getIp());
            opLog.setUserId(AuthSupport.getLoginId());
            opLog.setCompId(AuthSupport.getCompId());
            opLog.setBusinessType(BusinessType.DELETE);
            opLog.setModule("表结构同步（破坏性）");
            opLog.setSuccess(true);
            opLog.setBody("数据源[" + dsName + "]表[" + table + "]执行破坏性变更：" + sql);
            logService.addOpLog(opLog);
        } catch (RuntimeException e) {
            //审计失败不影响 DDL 结果，但必须留痕
            log.warn("[schemaSync]破坏性变更审计日志写入失败：{}", e.getMessage());
        }
    }

    /**
     * 数据源分组清单（主库按 provider 收集；日志库按 {@link LogService#SYNC_TABLES}；
     * 日志表与主库同库时按表名去重，避免同一张表被扫两次）
     *
     * @return 数据源分组
     */
    private List<DsGroup> groups() {
        var groups = new ArrayList<DsGroup>();
        var masterTables = byTableName(TableSyncTableCollector.collectSyncTables(Solon.context()));
        groups.add(new DsGroup(DS_MASTER, "主库（平台系统表）", null, db, masterTables));
        var logQuery = logService.logQuery();
        if (logQuery == null) {
            groups.add(new DsGroup(DS_LOG, "日志库（日志表）", "日志数据源尚未初始化完成，请稍后重新扫描", db, Map.of()));
            return groups;
        }
        var logTables = new TreeMap<String, Class<?>>(String.CASE_INSENSITIVE_ORDER);
        var logEntities = new ArrayList<Class<?>>(List.of(LogService.SYNC_TABLES));
        for (var provider : Solon.context().getBeansOfType(ILogTableProvider.class)) {
            logEntities.addAll(provider.tables());
        }
        for (var entity : logEntities) {
            var name = DynamicTableFacade.tableNameOrNull(entity);
            if (name != null && !masterTables.containsKey(name)) {
                logTables.put(name, entity);
            }
        }
        var notice = logService.useMasterInLog()
                ? "日志表与主库同库（open-loom.log.useMasterInLog=true），已排除与主库重复的表"
                : null;
        groups.add(new DsGroup(DS_LOG, "日志库（日志表）", notice, logQuery, logTables));
        return groups;
    }

    /**
     * 实体清单 → 物理表名清单（忽略大小写，按表名排序）
     *
     * @param entities 实体全名 → 实体类
     * @return 物理表名 → 实体类
     */
    private Map<String, Class<?>> byTableName(Map<String, Class<?>> entities) {
        var byTable = new TreeMap<String, Class<?>>(String.CASE_INSENSITIVE_ORDER);
        for (var entity : entities.values()) {
            var name = DynamicTableFacade.tableNameOrNull(entity);
            if (name != null) {
                byTable.putIfAbsent(name, entity);
            }
        }
        return byTable;
    }

    /**
     * 按名称取数据源分组（仅允许 master / log）
     *
     * @param dsName 数据源名称
     * @return 数据源分组
     */
    private DsGroup findGroup(String dsName) {
        for (var group : groups()) {
            if (group.dsName().equals(dsName)) {
                return group;
            }
        }
        throw new ArgumentException("不支持的数据源[" + dsName + "]");
    }

    /**
     * 按表名取受管实体（只允许执行受管平台表清单内的表，避免对任意表执行 DDL）
     *
     * @param group     数据源分组
     * @param tableName 物理表名
     * @return 实体类
     */
    private Class<?> findManagedEntity(DsGroup group, String tableName) {
        for (var entry : group.tables().entrySet()) {
            if (entry.getKey().equalsIgnoreCase(tableName)) {
                return entry.getValue();
            }
        }
        throw new ArgumentException("表[" + tableName + "]不在受管平台表清单内，禁止执行");
    }

    /**
     * 构造跳过项
     *
     * @param key        差异项结构指纹
     * @param objectName 对象名
     * @param reason     跳过原因
     * @return 跳过项
     */
    private SchemaSkippedItemDTO skippedItem(String key, @Nullable String objectName, String reason) {
        var skipped = new SchemaSkippedItemDTO();
        skipped.setKey(key);
        skipped.setObjectName(objectName);
        skipped.setReason(reason);
        return skipped;
    }

    /**
     * 执行顺序：建表 → 补列 → 改型 → NOT NULL → 表注释 → 主键 → 建索引 → 删索引 → 删列
     *
     * @param item 差异项
     * @return 排序值（升序执行）
     */
    private static int executeOrder(EntityDiffItem item) {
        return switch (item.category()) {
            case TABLE -> 0;
            case COLUMN -> switch (item.kind()) {
                case MISSING -> 10;
                case TYPE_MISMATCH -> 20;
                case NULLABLE_MISMATCH -> 30;
                default -> 90;
            };
            case TABLE_COMMENT -> 40;
            case PRIMARY_KEY -> 50;
            case INDEX -> item.kind() == EntityDiffItem.Kind.MISSING ? 60 : 80;
        };
    }

    /**
     * 数据源分组（扫描与执行共用的数据源 + 表清单）
     *
     * @param dsName 数据源名称
     * @param dsLabel 数据源展示名
     * @param notice 数据源说明，可为 null
     * @param query  目标数据源
     * @param tables 物理表名 → 实体类
     */
    private record DsGroup(String dsName, String dsLabel, @Nullable String notice, EasyEntityQuery query,
                           Map<String, Class<?>> tables) {
    }
}
