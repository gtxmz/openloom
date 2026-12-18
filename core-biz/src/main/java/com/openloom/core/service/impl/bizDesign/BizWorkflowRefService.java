package com.openloom.core.service.impl.bizDesign;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowRefEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowVersionEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.domain.flow.definition.FlowRefScanner;
import com.openloom.core.service.bizDesign.IBizWorkflowRefService;
import com.openloom.core.service.impl.flow.FlowNodeHandler;
import com.openloom.core.service.impl.flow.FlowNodeRegistry;
import com.openloom.core.utils.DbUtils;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 业务工作流引用反向表维护（建表/重建/补齐/反查）
 * <p>与 {@link BizViewRefService} 对称：不继承 {@code BaseService}（父类 db 字段异步回填，
 * 赶不上 {@code @Init} 期的全量重建），统一走 {@link DbUtils#getEasyEntityQuery()} 现取现用。</p>
 * <p>引用查询的组装（业务名、可信度分级、版本聚合）留在 {@code BizDesignService.getModelReferences}，
 * 本服务只负责反向表的写入与按信号反查。</p>
 */
@Component
@Valid
@Slf4j
public class BizWorkflowRefService implements IBizWorkflowRefService, TableSyncProvider {
    /**
     * 批量插入的每批行数（与 {@link BizViewRefService} 同口径）
     */
    private static final int INSERT_BATCH = 500;
    /**
     * 全量重建时每批扫描的工作流数：工作流行含 definition 一个 longtext
     */
    private static final int SCAN_BATCH = 50;
    /**
     * 表达式标识符 token 的切分模式：字段名是数据库列名，只含 ASCII 标识符字符；
     * token 集合与 {@link FlowRefScanner#expressionReferences} 的词边界命中集合精确等价
     */
    private static final Pattern IDENTIFIER_TOKENS = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一建表/补列；失败不阻断启动）
     */
    public static final Class<?>[] SYNC_TABLES = {SysBizWorkflowRefEntity.class};

    /**
     * 节点注册表：同时是「节点类型 → 字段引用收集」的提供者表
     */
    @Inject
    private FlowNodeRegistry flowNodeRegistry;

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    public boolean fatalOnFailure() {
        return false;
    }

    /**
     * 启动补齐：表为空（首次上线或启动同步刚建表）时全量重建；建表/补列已由 TableSchemaSyncInitializer 统一完成。
     * 正常运行中所有写入路径都带版本号或显式 null=草稿，不存在「旧口径行」判据，无需版本回填检查
     * <p>整段 catch Throwable：反向表缺失只会让引用查询漏报，不该让整个应用起不来。
     * 失败时日志里给出管理员手动重建的入口。</p>
     */
    @Init
    public void init() {
        try {
            if (!hasAnyRow()) {
                rebuildAll("启动补齐：反向表为空");
            }
        } catch (Throwable e) {
            log.error("工作流引用反向表初始化失败，模型/字段的引用查询会漏报工作流引用，请调用 /bizDesign/rebuildWorkflowRefs 重建", e);
        }
    }

    @Override
    public void rebuild(Long workflowId) {
        if (workflowId == null) {
            return;
        }
        var db = DbUtils.getEasyEntityQuery();
        rebuild(db, db.queryable(SysBizWorkflowEntity.class).whereById(workflowId).firstOrNull(), workflowId);
    }

    @Override
    public void rebuildQuietly(Long workflowId) {
        try {
            rebuild(workflowId);
        } catch (Throwable e) {
            //单工作流重建的删/插发生在调用方（工作流保存/发布）事务里：删成功而插失败会留下「部分信号」，
            //比没有信号更误导。清掉该工作流的残留行，宁可漏报也不给错报；漏报由日志 + 下次保存/重建兜底
            log.error("工作流[{}]的引用信号重建失败，已清除其残留信号行，该工作流的引用查询会漏报", workflowId, e);
            try {
                DbUtils.getEasyEntityQuery().deletable(SysBizWorkflowRefEntity.class)
                        .where(ref -> ref.workflowId().eq(workflowId)).allowDeleteStatement(true).executeRows();
            } catch (Throwable cleanupError) {
                log.error("工作流[{}]的残留信号行清除失败，引用查询可能给出错报，请调用 /bizDesign/rebuildWorkflowRefs 重建", workflowId, cleanupError);
            }
        }
    }

    @Override
    public void rebuildAll(String reason) {
        var start = System.currentTimeMillis();
        var db = DbUtils.getEasyEntityQuery();
        var workflowCount = 0;
        var refCount = 0;
        var failed = new ArrayList<String>();
        //先清空整表：已逻辑删除的工作流不会再被游标扫到，若不清空，它们的信号行会永久残留成脏数据
        deleteAll(db);
        long lastId = 0;
        try {
            while (true) {
                Long cursor = lastId;//lambda捕获需effectively final
                var workflows = db.queryable(SysBizWorkflowEntity.class)
                        .where(w -> w.id().gt(cursor))
                        .orderBy(w -> w.id().asc())
                        .limit(0, SCAN_BATCH).toList();
                if (ListUtils.isEmpty(workflows)) {
                    break;
                }
                lastId = workflows.getLast().getId();
                for (var workflow : workflows) {
                    workflowCount++;
                    try {
                        //重建前重查最新 JSON：分页快照可能已被并发保存刷新，重查把「新信号被旧 JSON 覆盖」
                        //的窗口从一页压缩到单行读改之间；工作流中途被逻辑删除时 latest 为 null，清空即完成
                        var latest = db.queryable(SysBizWorkflowEntity.class).whereById(workflow.getId()).firstOrNull();
                        refCount += rebuild(db, latest, workflow.getId());
                    } catch (Throwable e) {
                        //单个工作流脏数据不该让整次重建失败：漏一个工作流的引用比一个都建不出来好得多
                        log.error("工作流[{}]的引用信号重建失败", workflow.getId(), e);
                        failed.add(workflow.getId() + "[" + workflow.getName() + "]：" + e.getMessage());
                    }
                }
                if (workflows.size() < SCAN_BATCH) {
                    break;
                }
            }
        } catch (Throwable e) {
            //半空的反向表比空表更危险：@Init 只认「整表为空」，半空态有行、永不自愈，
            //漏报会让管理员误判字段无人使用并删掉它。清空回未建索引态，下次启动或手动重建即可完整重来
            log.error("工作流引用反向表全量重建失败（{}），开始回退清空反向表，请调用 /bizDesign/rebuildWorkflowRefs 重建", reason, e);
            try {
                deleteAll(db);
            } catch (Throwable cleanupError) {
                //连清空都失败（连接级故障）：保持半空态如实上报，靠日志提示管理员人工介入
                log.error("反向表回退清空失败，当前处于半空态，引用查询会漏报，请人工清理 sys_biz_workflow_ref 后重建", cleanupError);
            }
        }
        if (!failed.isEmpty()) {
            log.error("工作流引用反向表重建中断（{}）：{}个工作流重建失败，引用查询对其会漏报，请调用 /bizDesign/rebuildWorkflowRefs 重建", reason, failed.size());
        } else {
            log.info("工作流引用反向表重建完成（{}）：工作流{}个，信号{}行，耗时{}ms",
                    reason, workflowCount, refCount, System.currentTimeMillis() - start);
        }
    }

    @Override
    public List<SysBizWorkflowRefEntity> findRefs(String refKind, Collection<String> refValues) {
        if (StringUtils.isEmpty(refKind) || ListUtils.isEmpty(refValues)) {
            return List.of();
        }
        return DbUtils.getEasyEntityQuery().queryable(SysBizWorkflowRefEntity.class)
                .where(ref -> ref.refKind().eq(refKind))
                .where(ref -> ref.refValue().in(refValues))
                .toList();
    }

    /**
     * 重建单个工作流的信号：按 workflowId 物理删后批量插
     * <p>信号来源是「主表当前内容（草稿，版本号=null）+ 版本表全部发布快照（版本号=各快照版本号）」，
     * 覆盖全部版本才能回答「该字段的哪些版本被引用」（含回滚后会重新生效的旧版本）。
     * 与视图反向表不同，草稿与快照不按版本号去重——草稿可能已被编辑但未重新发布，
     * 它的信号必须单独保留供前端区分「草稿/vN」。本表不继承 Entity、没有 deleted 列，
     * {@code deletable} 发的是真 DELETE，先删后插不会撞唯一键。
     * 工作流为 null（不存在或已逻辑删除）时清空即完成。</p>
     *
     * @return 写入的信号行数
     */
    private int rebuild(EasyEntityQuery db, @Nullable SysBizWorkflowEntity workflow, Long workflowId) {
        db.deletable(SysBizWorkflowRefEntity.class).where(ref -> ref.workflowId().eq(workflowId)).allowDeleteStatement(true).executeRows();
        if (workflow == null) {
            return 0;
        }
        var rows = new ArrayList<>(buildRows(workflowId, null, workflow.getDefinition()));
        db.queryable(SysBizWorkflowVersionEntity.class).where(v -> v.workflowId().eq(workflowId)).toList()
                .forEach(ver -> rows.addAll(buildRows(workflowId, ver.getVersion(), ver.getDefinition())));
        if (rows.isEmpty()) {
            return 0;
        }
        ListUtils.splitList(rows, INSERT_BATCH).forEach(batch -> db.insertable(batch).batch().executeRows());
        return rows.size();
    }

    /**
     * 引用提供者表：注册表与本服务的 {@code @Init} 执行顺序不保证，未收集完成时回落内置注册表，
     * 避免启动补齐把反向表扫成空表（漏报会让管理员误删在用字段）
     */
    private Map<String, FlowNodeHandler> refProviders() {
        var registry = flowNodeRegistry;
        if (registry == null || registry.handlers().isEmpty()) {
            return FlowNodeRegistry.builtinOnly().handlers();
        }
        return registry.handlers();
    }

    /**
     * 解析流程定义 JSON 并组装信号行（模型侧集合不入库，查询时实时算，故模型字段增删改名不会让本表变脏）
     * <p>EXPRESSION 档把表达式原文拆成标识符 token 逐个落行；其余档信号值超长（不可能的字段名/ID）丢弃。</p>
     */
    private List<SysBizWorkflowRefEntity> buildRows(Long workflowId, @Nullable Integer version, @Nullable String definition) {
        var signals = FlowRefScanner.scan(definition, refProviders());
        if (signals.isEmpty()) {
            return List.of();
        }
        var now = LocalDateTime.now();
        var rows = new ArrayList<SysBizWorkflowRefEntity>();
        for (var hit : signals.hits()) {
            if (hit.source() == FlowRefScanner.RefSource.EXPRESSION) {
                //表达式原文太长没法索引，落 token 行：token 集合与查询侧词边界匹配的命中集合精确等价
                for (String token : identifierTokens(hit.value())) {
                    if (token.length() <= SysBizWorkflowRefEntity.MAX_VALUE_LENGTH) {
                        rows.add(buildRow(workflowId, version, hit.source().name(), token, hit.node(), now));
                    }
                }
            } else if (StringUtils.isNotEmpty(hit.value()) && hit.value().length() <= SysBizWorkflowRefEntity.MAX_VALUE_LENGTH) {
                rows.add(buildRow(workflowId, version, hit.source().name(), hit.value(), hit.node(), now));
            }
        }
        return rows;
    }

    private SysBizWorkflowRefEntity buildRow(Long workflowId, @Nullable Integer version, String refKind, String refValue,
                                             @Nullable String node, LocalDateTime now) {        var row = new SysBizWorkflowRefEntity();
        //不依赖 easy-query 拦截器隐式填主键：本实体不继承 Entity，显式赋值让写入路径一眼可查
        row.setId(IdUtils.getId());
        row.setWorkflowId(workflowId);
        row.setRefKind(refKind);
        row.setRefValue(refValue);
        row.setRefDetail(node == null || node.length() <= SysBizWorkflowRefEntity.MAX_DETAIL_LENGTH
                ? node : node.substring(0, SysBizWorkflowRefEntity.MAX_DETAIL_LENGTH));
        row.setRefVersion(version);
        row.setCreateTime(now);
        return row;
    }

    /**
     * 提取表达式中的全部标识符 token（去重保序）
     * <p>等价性依据：{@link FlowRefScanner#expressionReferences} 用 {@code \b词边界} 匹配字段名，
     * 字段名是合法 ASCII 标识符，故「表达式命中字段X」⇔「X 是表达式的一个 token」；
     * 两侧都先剥离流程变量命名空间访问文本（{@link FlowRefScanner#stripFlowVariableAccess}），口径一致。</p>
     */
    private Set<String> identifierTokens(@Nullable String expression) {
        if (StringUtils.isEmpty(expression)) {
            return Set.of();
        }
        var tokens = new LinkedHashSet<String>();
        var matcher = IDENTIFIER_TOKENS.matcher(FlowRefScanner.stripFlowVariableAccess(expression));
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        return tokens;
    }

    /**
     * 清空整表反向信号（重建前后与失败回退共用）
     * <p>必须带 where 条件，ORM 禁止无条件全表删</p>
     */
    private void deleteAll(EasyEntityQuery db) {
        db.deletable(SysBizWorkflowRefEntity.class).where(ref -> ref.id().gt(0L)).allowDeleteStatement(true).executeRows();
    }

    /**
     * 反向表是否已有任何信号行（启动补齐的判据；取一行即止，不 count 全表）
     */
    private boolean hasAnyRow() {
        return !DbUtils.getEasyEntityQuery().queryable(SysBizWorkflowRefEntity.class)
                .where(ref -> ref.id().gt(0L))
                .limit(0, 1).toList().isEmpty();
    }
}
