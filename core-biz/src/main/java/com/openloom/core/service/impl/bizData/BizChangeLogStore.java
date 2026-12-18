package com.openloom.core.service.impl.bizData;

import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.LockType;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.flow.SysBizDataChangeLogEntity;
import com.openloom.core.domain.flow.proxy.SysBizDataChangeLogEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static com.openloom.core.service.impl.schema.DynamicTableFacade.columnName;

/**
 * 业务数据变更记录存储器：变更日志按「数据行创建年份」分表，表名=表前缀_年份。
 * 分片键=数据行 create_time（审计字段不可变，同一数据行的全部日志永远只落其创建年份的年表，路由由数据计算得出，无需登记）：
 * 读=按数据行创建年份路由年表，写=年表。
 */
@Component
@Valid
@XSlf4j
public class BizChangeLogStore extends BaseService<SysBizDataChangeLogEntity, SysBizDataChangeLogEntityProxy> {
    /**
     * 年表名前缀（与 SysBizDataChangeLogEntity 的 @Table 表名一致）
     */
    private static final String TABLE_PREFIX = "sys_biz_data_change_log";

    @Inject
    private ILockService lockService;

    /**
     * 年表存在性正缓存：只缓存「存在」。不存在不缓存——建表可能发生在其他节点，
     * 负缓存会让本节点漏读日志，并发合并判定（version&gt;基线）会把漏读误判为「基线后无变化」而错误放行重放，
     * 宁可对缺失表每次多查一次元数据
     */
    private final Set<String> existingTables = ConcurrentHashMap.newKeySet();

    /**
     * 年表补列正缓存：进程内每表只做一次「缺列比对+补列 DDL」，此后仅 Set 命中短路
     * （存量年表补齐实体新增列的 DDL 低频一次；不复用 existingTables 是因为两者语义不同：表存在≠列齐）
     */
    private final Set<String> syncedTables = ConcurrentHashMap.newKeySet();

    /**
     * 启动时确保当前年份年表存在（异步与其他 @Init 重叠）；失败仅告警不阻断启动，写路径 {@link #ensureCreate(LocalDateTime)} 兜底
     */
    @Init(async = true)
    public void init() {
        try {
            ensureCreate(LocalDateTime.now());
        } catch (Exception e) {
            log.warn("业务数据变更记录年表启动检查失败，交由写路径兜底: {}", e.getMessage(), e);
        }
    }

    /**
     * 从数据行快照提取分片键（创建时间）：创建时间列名按 Entity.Fields.createTime 经数据源 NameConversion 现场推导（map 族 API 不做命名转换）
     *
     * @param dataRow 数据行快照（物理列名→值）；可为 null
     * @return 数据行创建时间；行缺失或值无法识别时为 null（调用方走兜底）
     */
    static LocalDateTime shardKeyOf(Map<String, Object> dataRow) {
        return shardKeyOf(dataRow, columnName(Entity.Fields.createTime));
    }

    /**
     * 从数据行快照按显式创建时间列名提取分片键：map 查询的日期时间列常见 LocalDateTime/java.sql.Timestamp 两种形态，统一归一
     * <p>列名由调用方给定、不依赖数据源推导，纯函数形态供单元测试直接验证归一化逻辑</p>
     *
     * @param dataRow          数据行快照（物理列名→值）；可为 null
     * @param createTimeColumn 创建时间物理列名
     * @return 数据行创建时间；行缺失或值无法识别时为 null（调用方走兜底）
     */
    static LocalDateTime shardKeyOf(Map<String, Object> dataRow, @NonNull String createTimeColumn) {
        if (dataRow == null) {
            return null;
        }
        var value = dataRow.get(createTimeColumn);
        if (value instanceof LocalDateTime time) {
            return time;
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        return null;
    }

    /**
     * 解析数据行创建年份对应的年表名
     *
     * @param rowCreateTime 数据行创建时间
     * @return 年表物理表名（表前缀_年份）
     */
    static String shardTable(@NonNull LocalDateTime rowCreateTime) {
        return TABLE_PREFIX + "_" + rowCreateTime.getYear();
    }

    /**
     * 分页查询数据行变更记录（按数据行创建年份路由年表，id 倒序，供详情页「数据变更」页签展示）
     *
     * @param modelId       数据模型ID
     * @param dataId        业务数据ID
     * @param rowCreateTime 数据行创建时间（路由键）；null 表示数据行不可读，返回空页
     * @param pageNum       页码（从1开始）
     * @param pageSize      每页行数
     * @return 变更日志分页结果（id 倒序）；无记录返回空页
     */
    public EasyPageResult<SysBizDataChangeLogEntity> pageByData(Long modelId, Long dataId, LocalDateTime rowCreateTime,
                                                                int pageNum, int pageSize) {
        if (rowCreateTime == null) {
            return new DefaultPageResult<>(0, List.of());
        }
        var yearTable = shardTable(rowCreateTime);
        if (!ensureKnown(yearTable)) {
            //年表不存在=该数据行从未写过日志，等价空集，直接查会报表不存在的错误
            return new DefaultPageResult<>(0, List.of());
        }
        return db.queryable(SysBizDataChangeLogEntity.class)
                .asTable(yearTable)
                .where(l -> l.modelId().eq(modelId))
                .where(l -> l.dataId().eq(dataId))
                .orderBy(l -> l.id().desc())
                .toPageResult(pageNum, pageSize);
    }

    /**
     * 查询数据行在基线版本之后的变更日志（按数据行创建年份路由年表，version 升序，供并发不相交合并判定）
     *
     * @param modelId         数据模型ID
     * @param dataId          业务数据ID
     * @param rowCreateTime   数据行创建时间（路由键）；null 表示数据行不可读，返回空列表
     * @param expectedVersion 提交携带的基线版本
     * @return 基线之后的变更日志（version 升序，同版本按 id 升序即同一次生效的多个编辑批次按提交先后排列）；无记录返回空列表
     */
    public List<SysBizDataChangeLogEntity> listAfterVersion(Long modelId, Long dataId, LocalDateTime rowCreateTime,
                                                            Long expectedVersion) {
        if (rowCreateTime == null) {
            return new ArrayList<>();
        }
        var yearTable = shardTable(rowCreateTime);
        if (!ensureKnown(yearTable)) {
            return new ArrayList<>();
        }
        return db.queryable(SysBizDataChangeLogEntity.class)
                .asTable(yearTable)
                .where(l -> l.modelId().eq(modelId))
                .where(l -> l.dataId().eq(dataId))
                .where(l -> l.version().gt(expectedVersion))
                .orderBy(l -> {
                    l.version().asc();
                    l.id().asc();
                })
                .toList();
    }

    /**
     * 落库变更日志到数据行创建年份年表（与业务写库同事务；审计字段由拦截器填充，脚本节点无登录态时 create_by 为空，前端显示为系统）
     * 前置契约：调用方必须在事务的任何写库动作之前先调 {@link #ensureCreate(LocalDateTime)} 建好年表
     * （见 updateDataRow），本方法不再建表——事务中段执行 DDL 会被部分方言隐式提交，把已写入的业务数据提前提交
     *
     * @param changeLog     变更日志实体；null 表示无实质变更，直接跳过
     * @param rowCreateTime 数据行创建时间（路由键）
     */
    public void insert(SysBizDataChangeLogEntity changeLog, LocalDateTime rowCreateTime) {
        if (changeLog == null) {
            return;
        }
        db.insertable(changeLog).asTable(shardTable(rowCreateTime)).executeRows();
    }

    /**
     * 逐条落库一批变更日志到数据行创建年份年表（与业务写库同事务；供编辑流程生效时按编辑批次拆建日志使用，
     * 一次 apply 的多个批次日志同 version 连续插入）。
     * 与 {@link #insert} 的区别：经 IGNORE_AUDIT 跳过审计列强制填充——每条的创建人/创建人IP/创建时间=
     * 该批实际编辑人与其编辑时刻（暂存期已采集），而非落库时刻的当前登录人；id/逻辑删除/租户等列不受影响。
     * 前置契约与 insert 相同：调用方在事务内任何写库动作之前先调 {@link #ensureCreate(LocalDateTime)} 建好年表
     *
     * @param changeLogs    变更日志实体列表；null 或空列表直接跳过
     * @param rowCreateTime 数据行创建时间（路由键）
     */
    public void insertBatch(List<SysBizDataChangeLogEntity> changeLogs, LocalDateTime rowCreateTime) {
        if (changeLogs == null || changeLogs.isEmpty()) {
            return;
        }
        var table = shardTable(rowCreateTime);
        //仅本次插入跳过审计列强制填充：日志归属=该批编辑人（暂存期采集），而非 apply 落库时的当前登录人
        var config = Map.of(EasyQueryConfigType.IGNORE_AUDIT, List.of(SysBizDataChangeLogEntity.class));
        //单批 500：一次网络往返提交，避免逐条 insert 在长事务内放大锁持有时间
        ListUtils.splitList(changeLogs, 500).forEach(batch -> db.insertable(batch).asTable(table)
                .configure(c -> c.setConfigureArgument(config))
                .batch().executeRows());
    }

    /**
     * 确保数据行创建年份年表存在，缺失时建表（供写路径在事务内任何写库动作之前调用）
     *
     * @param rowCreateTime 数据行创建时间（路由键）
     */
    public void ensureCreate(LocalDateTime rowCreateTime) {
        doEnsureCreate(shardTable(rowCreateTime));
    }

    /**
     * 确认年表存在（供读路径判空跳查：不存在的年表等价空集，直接查会报表不存在的错误）。
     * 只缓存肯定结果，不缓存否定结果（见 existingTables 注释）；
     * 表存在即顺带确保列齐（存量年表缺实体新增列时，读路径引用新列同样报表列不存在）
     *
     * @param table 年表物理表名
     * @return true=表已存在
     */
    private boolean ensureKnown(String table) {
        if (existingTables.contains(table)) {
            ensureColumns(table);
            return true;
        }
        var exists = DynamicTableFacade.exists(db, table);
        if (exists) {
            existingTables.add(table);
            ensureColumns(table);
        }
        return exists;
    }

    /**
     * 确保年表存在，缺失时建表：分布式锁内二次确认+幂等建表，锁 key 全表级共享（建表低频，不值得按年拆锁）
     *
     * @param table 年表物理表名
     */
    private void doEnsureCreate(String table) {
        if (ensureKnown(table)) {
            return;
        }
        lockService.tryLock(LockKey.BIZ_CHANGE_LOG_TABLE_CREATE, "变更记录年表建表", LockType.NORMAL, 30, TimeUnit.SECONDS, () -> {
            //锁内复查：等锁期间其他节点可能已建好，createTable 遇已存在表会报错
            if (!DynamicTableFacade.exists(db, table)) {
                //建表走独立连接：此处可能正处于业务事务中（流程审批通过等路径在事务中途才发现要建年表），
                //事务内 DDL 会把前面已写的业务数据隐式提交。表不存在说明该事务必然没写过它，独立连接不会争锁
                DynamicTableFacade.createTableDetached(table, SysBizDataChangeLogEntity.class);
                log.info("业务数据变更记录年表已创建: {}", table);
            }
            existingTables.add(table);
        });
        //锁外补列：兼容「等锁期间其他节点已存在旧结构表」的极端情形；锁外调用避免同锁嵌套
        ensureColumns(table);
    }

    /**
     * 确保年表补齐实体声明列并比对索引（存量年表升级场景：表已存在但缺实体新增列，读写引用该列均报表列不存在）。
     * 与建表共用同把锁串行、进程内每表只做一次；锁内二次确认防同进程并发等锁期间重复比对
     *
     * @param table 年表物理表名
     */
    private void ensureColumns(String table) {
        if (syncedTables.contains(table)) {
            return;
        }
        lockService.tryLock(LockKey.BIZ_CHANGE_LOG_TABLE_CREATE, "变更记录年表补列", LockType.NORMAL, 30, TimeUnit.SECONDS, () -> {
            if (syncedTables.contains(table)) {
                return;
            }
            var added = DynamicTableFacade.syncColumns(db, table, SysBizDataChangeLogEntity.class);
            if (!added.isEmpty()) {
                log.info("业务数据变更记录年表已补列: {} -> {}", table, added);
            }
            DynamicTableFacade.syncIndexes(db, table, SysBizDataChangeLogEntity.class);
            syncedTables.add(table);
        });
    }
}
