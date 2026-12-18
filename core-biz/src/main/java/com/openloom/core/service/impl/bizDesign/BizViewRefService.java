package com.openloom.core.service.impl.bizDesign;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.RefSignalScanner;
import com.openloom.core.domain.bizDesign.SysBizViewEntity;
import com.openloom.core.domain.bizDesign.SysBizViewRefEntity;
import com.openloom.core.domain.bizDesign.SysBizViewVersionEntity;
import com.openloom.core.domain.bizDesign.ViewRefRebuildResultDTO;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.bizDesign.IBizViewRefService;
import com.openloom.core.utils.DbUtils;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 业务视图引用反向表维护（建表/重建/补齐/反查）
 * <p>不继承 {@code BaseService}：父类的 db 字段靠 {@code DbUtils.getEasyEntityQueryAsync} 异步回填，
 * 而本服务要在 {@code @Init} 期就跑全量重建，那时 db 可能仍为 null。统一走
 * {@link DbUtils#getEasyEntityQuery()} 现取现用，既避开这个时序坑，也让「启动期」与「请求期」走同一条路径。</p>
 * <p>引用查询的组装（业务名、模块全路径、可信度分级）留在 {@code BizDesignService.getModelReferences}，
 * 本服务只负责反向表的写入与按信号反查。</p>
 */
@Component
@Valid
@Slf4j
public class BizViewRefService implements IBizViewRefService, TableSyncProvider {
    /**
     * 批量插入的每批行数（与 NoticeService 物化接收记录同口径）
     */
    private static final int INSERT_BATCH = 500;
    /**
     * 全量重建时每批扫描的视图数：视图行含 schema/overrides 两个 longtext，批量取太大等于把它们全捞进堆
     */
    private static final int SCAN_BATCH = 50;

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一建表/补列；失败不阻断启动）
     */
    public static final Class<?>[] SYNC_TABLES = {SysBizViewRefEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    public boolean fatalOnFailure() {
        return false;
    }

    /**
     * 启动补齐：表为空（首次上线、历史数据未回填或启动同步刚建表）或存在旧口径行
     * （view_version 为 null，加列升级的遗留）时全量重建；建表/补列已由 TableSchemaSyncInitializer 统一完成
     * <p>整段 catch Throwable：反向表缺失只会让引用查询漏报，不该让整个应用起不来。
     * 失败时日志里给出管理员手动重建的入口。</p>
     */
    @Init
    public void init() {
        try {
            if (!hasAnyRow()) {
                rebuildAll("启动补齐：反向表为空");
            } else if (hasLegacyRows()) {
                rebuildAll("启动补齐：版本列回填");
            }
        } catch (Throwable e) {
            log.error("视图引用反向表初始化失败，模型/字段的引用查询会漏报，请调用 /bizDesign/rebuildViewRefs 重建", e);
        }
    }

    @Override
    public void rebuild(Long viewId) {
        if (viewId == null) {
            return;
        }
        var db = DbUtils.getEasyEntityQuery();
        rebuild(db, db.queryable(SysBizViewEntity.class).whereById(viewId).firstOrNull(), viewId);
    }

    @Override
    public void rebuildQuietly(Long viewId) {
        try {
            rebuild(viewId);
        } catch (Throwable e) {
            //单视图重建的删/插发生在调用方（视图保存）事务里：删成功而插失败会留下「部分信号」，
            //比没有信号更误导。清掉该视图的残留行，宁可漏报也不给错报；漏报由日志 + 下次保存/重建兜底
            log.error("视图[{}]的引用信号重建失败，已清除其残留信号行，该视图的引用查询会漏报", viewId, e);
            try {
                DbUtils.getEasyEntityQuery().deletable(SysBizViewRefEntity.class)
                        .where(ref -> ref.viewId().eq(viewId)).allowDeleteStatement(true).executeRows();
            } catch (Throwable cleanupError) {
                log.error("视图[{}]的残留信号行清除失败，引用查询可能给出错报，请调用 /bizDesign/rebuildViewRefs 重建", viewId, cleanupError);
            }
        }
    }

    @Override
    public ViewRefRebuildResultDTO rebuildAll(String reason) {
        var start = System.currentTimeMillis();
        var db = DbUtils.getEasyEntityQuery();
        var result = new ViewRefRebuildResultDTO();
        var viewCount = 0;
        var refCount = 0;
        //先清空整表：已逻辑删除的视图不会再被游标扫到，若不清空，它们的信号行会永久残留成脏数据
        deleteAll(db);
        long lastId = 0;
        try {
            while (true) {
                Long cursor = lastId;//lambda捕获需effectively final
                var views = db.queryable(SysBizViewEntity.class)
                        .where(view -> view.id().gt(cursor))
                        .orderBy(view -> view.id().asc())
                        .limit(0, SCAN_BATCH).toList();
                if (ListUtils.isEmpty(views)) {
                    break;
                }
                lastId = views.getLast().getId();
                for (var view : views) {
                    viewCount++;
                    try {
                        //重建前重查最新 JSON：分页快照可能已被并发保存刷新，重查把「新信号被旧 JSON 覆盖」
                        //的窗口从一页压缩到单行读改之间；视图中途被逻辑删除时 latest 为 null，清空即完成
                        var latest = db.queryable(SysBizViewEntity.class).whereById(view.getId()).firstOrNull();
                        refCount += rebuild(db, latest, view.getId());
                    } catch (Throwable e) {
                        //单个视图脏数据不该让整次重建失败：漏一个视图的引用比一个都建不出来好得多
                        log.error("视图[{}]的引用信号重建失败", view.getId(), e);
                        result.getFailed().add(view.getId() + "[" + view.getName() + "]：" + e.getMessage());
                    }
                }
                if (views.size() < SCAN_BATCH) {
                    break;
                }
            }
        } catch (Throwable e) {
            //半空的反向表比空表更危险：@Init 只认「整表为空」，半空态有行、永不自愈，
            //漏报会让管理员误判字段无人使用并删掉它。清空回未建索引态，下次启动或手动重建即可完整重来
            log.error("视图引用反向表全量重建失败（{}），开始回退清空反向表，请调用 /bizDesign/rebuildViewRefs 重建", reason, e);
            try {
                deleteAll(db);
                result.setCleared(true);
            } catch (Throwable cleanupError) {
                //连清空都失败（连接级故障）：保持半空态如实上报，靠日志提示管理员人工介入
                log.error("反向表回退清空失败，当前处于半空态，引用查询会漏报，请人工清理 sys_biz_view_ref 后重建", cleanupError);
            }
        }
        result.setViewCount(viewCount);
        result.setRefCount(refCount);
        result.setElapsedMs(System.currentTimeMillis() - start);
        if (result.isCleared()) {
            log.error("视图引用反向表重建中断（{}）：反向表已清空，模型/字段的引用查询在重建前会漏报", reason);
        } else {
            log.info("视图引用反向表重建完成（{}）：视图{}个，信号{}行，耗时{}ms，失败{}个",
                    reason, viewCount, refCount, result.getElapsedMs(), result.getFailed().size());
        }
        return result;
    }

    @Override
    public List<SysBizViewRefEntity> findRefs(String refKind, Collection<String> refValues) {
        if (StringUtils.isEmpty(refKind) || ListUtils.isEmpty(refValues)) {
            return List.of();
        }
        return DbUtils.getEasyEntityQuery().queryable(SysBizViewRefEntity.class)
                .where(ref -> ref.refKind().eq(refKind))
                .where(ref -> ref.refValue().in(refValues))
                .toList();
    }

    /**
     * 重建单个视图的信号：按 viewId 物理删后批量插
     * <p>信号来源是「主表当前内容（版本号=view.version）+ 版本表全部历史快照（版本号=各快照版本号）」，
     * 覆盖全部历史版本才能回答「该字段的哪些版本被引用」（含回滚后会重新生效的旧版本）。
     * 与主表版本号相同的快照跳过：主表已扫过当前内容，落两份信号只会让同一版本重复计数。
     * 本表不继承 Entity、没有 deleted 列，{@code deletable} 发的是真 DELETE，
     * 所以先删后插不会撞唯一键，也不需要 upsert。视图为 null（不存在或已逻辑删除）时清空即完成。</p>
     *
     * @return 写入的信号行数
     */
    private int rebuild(EasyEntityQuery db, @Nullable SysBizViewEntity view, Long viewId) {
        db.deletable(SysBizViewRefEntity.class).where(ref -> ref.viewId().eq(viewId)).allowDeleteStatement(true).executeRows();
        if (view == null) {
            return 0;
        }
        var rows = new ArrayList<>(buildRows(view.getId(), view.getVersion(), view.getSchema(), view.getOverrides()));
        db.queryable(SysBizViewVersionEntity.class).where(v -> v.viewId().eq(viewId)).toList()
                .forEach(ver -> {
                    if (ver.getVersion() != null && !ver.getVersion().equals(view.getVersion())) {
                        rows.addAll(buildRows(viewId, ver.getVersion(), ver.getSchema(), ver.getOverrides()));
                    }
                });
        if (rows.isEmpty()) {
            return 0;
        }
        ListUtils.splitList(rows, INSERT_BATCH).forEach(batch -> db.insertable(batch).batch().executeRows());
        return rows.size();
    }

    /**
     * 解析视图 JSON 并组装信号行（模型侧集合不入库，查询时实时算，故模型字段增删改名不会让本表变脏）
     */
    private List<SysBizViewRefEntity> buildRows(Long viewId, Integer version, String schema, String overrides) {
        var signals = RefSignalScanner.scanView(schema, overrides);
        if (signals.isEmpty()) {
            return List.of();
        }
        var now = LocalDateTime.now();
        var rows = new ArrayList<SysBizViewRefEntity>();
        signals.modelIds().forEach(value -> rows.add(buildRow(viewId, version, SysBizViewRefEntity.KIND_MODEL_ID, value, now)));
        signals.fieldIds().forEach(value -> rows.add(buildRow(viewId, version, SysBizViewRefEntity.KIND_FIELD_ID, value, now)));
        signals.fieldKeys().forEach(value -> rows.add(buildRow(viewId, version, SysBizViewRefEntity.KIND_FIELD_KEY, value, now)));
        return rows;
    }

    private SysBizViewRefEntity buildRow(Long viewId, Integer version, String refKind, String refValue, LocalDateTime now) {
        var row = new SysBizViewRefEntity();
        //不依赖 easy-query 拦截器隐式填主键：本实体不继承 Entity，显式赋值让写入路径一眼可查
        row.setId(IdUtils.getId());
        row.setViewId(viewId);
        row.setRefKind(refKind);
        row.setRefValue(refValue);
        row.setViewVersion(version);
        row.setCreateTime(now);
        return row;
    }

    /**
     * 清空整表反向信号（重建前后与失败回退共用）
     * <p>必须带 where 条件，ORM 禁止无条件全表删</p>
     */
    private void deleteAll(EasyEntityQuery db) {
        db.deletable(SysBizViewRefEntity.class).where(ref -> ref.id().gt(0L)).allowDeleteStatement(true).executeRows();
    }

    /**
     * 反向表是否已有任何信号行（启动补齐的判据；取一行即止，不 count 全表）
     */
    private boolean hasAnyRow() {
        return !DbUtils.getEasyEntityQuery().queryable(SysBizViewRefEntity.class)
                .where(ref -> ref.id().gt(0L))
                .limit(0, 1).toList().isEmpty();
    }

    /**
     * 反向表是否残留旧口径行（view_version 为 null，加列升级前写入）
     * <p>旧行没有版本号，聚合时无法归入任何版本；全量重建一次即可回填。仅启动补齐时检查，
     * 正常运行中不会有写 null 版本号的路径</p>
     */
    private boolean hasLegacyRows() {
        return !DbUtils.getEasyEntityQuery().queryable(SysBizViewRefEntity.class)
                .where(ref -> ref.viewVersion().isNull())
                .limit(0, 1).toList().isEmpty();
    }
}
