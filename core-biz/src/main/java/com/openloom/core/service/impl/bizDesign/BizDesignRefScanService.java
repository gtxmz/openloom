package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.bizCalc.BizCalcConfig;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelEntityProxy;
import com.openloom.core.domain.bizModule.SysBizModuleEntity;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.domain.flow.definition.FlowRefScanner.FlowRefSignals;
import com.openloom.core.domain.flow.definition.FlowRefScanner.RefSource;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizDesign.IBizWorkflowRefService;
import com.openloom.core.service.bizDesign.IBizContentKindService;
import com.openloom.core.service.bizDesign.IBizViewRefService;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotNull;

import java.util.*;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignSupport.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignTypes.*;

/**
 * {@code BizDesignService} 拆分协作类：RefScan 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDesignRefScanService extends BaseService<SysBizDataModelEntity, SysBizDataModelEntityProxy> {

    @Inject
    private BizDesignFlowService flowService;
    @Inject
    private IBizContentKindService contentKindService;
    @Inject
    private IBizViewRefService viewRefService;
    @Inject
    private IBizWorkflowRefService workflowRefService;

    List<ModelRefViewDTO> getModelReferences(@NotNull(message = "模型ID不能为空") Long modelId, String fieldKey) {

        var model = queryById(modelId);
        AssertUtils.isTrue(model != null, "ID[" + modelId + "]不存在");
        SysBizDataModelFieldEntity targetField = null;
        if (StringUtils.isNotEmpty(fieldKey)) {
            targetField = db.queryable(SysBizDataModelFieldEntity.class).where(field -> {
                field.modelId().eq(modelId);
                field.fieldKey().eq(fieldKey);
            }).firstOrNull();
            AssertUtils.isTrue(targetField != null, "模型[" + model.getName() + "]下不存在字段[" + fieldKey + "]");
        }
        var target = buildRefTarget(model, targetField);
        var result = new ArrayList<>(viewReferences(target));
        result.addAll(workflowReferences(target));
        result.addAll(calcReferences(model, targetField));
        fillBusinessAndModule(result);
        return result;
    
    }

    /**
         * 字段计算（关联取值）引用：配置只存在字段行 calc_config JSON 里，视图/工作流反查看不到，单独解析。
         *
         * <p>整表查询命中 refModelId；字段查询同时命中本模型的 matchField 与被引用模型的 refMatchField/valueField，
         * 前者是本模型字段被删/改名后配置静默失效的路径。收集型扫描：命中后继续走完全部配置，不提前返回。</p>
         *
         * @param model       被查询的模型
         * @param targetField 被查询的字段；null 表示整表查询
         * @return 引用该模型/字段的字段计算配置，一行 = 一处引用
         */
    List<ModelRefViewDTO> calcReferences(SysBizDataModelEntity model, @Nullable SysBizDataModelFieldEntity targetField) {

        var rows = db.queryable(SysBizDataModelFieldEntity.class)
                .where(field -> {
                    field.calcEnabled().eq(true);
                    field.calcType().eq(BizQueryConstants.CALC_LOOKUP);
                })
                .toList();
        if (rows.isEmpty()) {
            return List.of();
        }
        var sourceModelIds = rows.stream().map(SysBizDataModelFieldEntity::getModelId).collect(Collectors.toSet());
        var sourceModelById = new HashMap<Long, SysBizDataModelEntity>();
        db.queryable(SysBizDataModelEntity.class).where(sourceModel -> sourceModel.id().in(sourceModelIds)).toList()
                .forEach(sourceModel -> sourceModelById.put(sourceModel.getId(), sourceModel));
        var result = new ArrayList<ModelRefViewDTO>();
        for (var row : rows) {
            BizCalcConfig config;
            try {
                config = JsonUtils.deserialize(row.getCalcConfig(), BizCalcConfig.class);
            } catch (Exception e) {
                log.warn("[CALC-REF] 字段[{}]的计算配置不是合法 JSON，引用反查跳过", row.getFieldKey(), e);
                continue;
            }
            if (config == null) {
                continue;
            }
            var refType = calcRefType(model, targetField, row, config);
            if (refType == null) {
                continue;
            }
            var sourceModel = sourceModelById.get(row.getModelId());
            var dto = new ModelRefViewDTO();
            dto.setRefKind("calc");
            dto.setRefType(refType);
            dto.setBusinessId(sourceModel == null ? null : sourceModel.getBusinessId());
            dto.setSourceModelId(row.getModelId());
            dto.setSourceModelName(sourceModel == null ? null : sourceModel.getName());
            dto.setSourceModelCode(sourceModel == null ? null : sourceModel.getCode());
            dto.setSourceFieldKey(row.getFieldKey());
            dto.setSourceFieldName(row.getName());
            dto.setRefDetail("引用模型[" + model.getName() + "]：本行 " + config.getMatchField()
                    + " = " + config.getRefMatchField() + "，取 " + config.getValueField());
            result.add(dto);
        }
        return result;
    
    }

    /**
         * 判定一处字段计算配置是否引用目标模型/字段
         *
         * @param model       被查询的模型
         * @param targetField 被查询的字段；null 表示整表查询
         * @param row         引用方字段行
         * @param config      引用方字段的计算配置
         * @return 引用方式；不命中返回 null
         */
    @Nullable String calcRefType(SysBizDataModelEntity model, @Nullable SysBizDataModelFieldEntity targetField,
                                         SysBizDataModelFieldEntity row, BizCalcConfig config) {

        if (targetField == null) {
            return Objects.equals(config.getRefModelId(), model.getId()) ? "关联取值-引用模型" : null;
        }
        if (Objects.equals(row.getModelId(), model.getId())
                && targetField.getFieldKey().equals(config.getMatchField())) {
            return "关联取值-本模型匹配字段";
        }
        if (!Objects.equals(config.getRefModelId(), model.getId())) {
            return null;
        }
        if (targetField.getFieldKey().equals(config.getValueField())) {
            return "关联取值-取值字段";
        }
        if (targetField.getFieldKey().equals(config.getRefMatchField())) {
            return "关联取值-引用匹配字段";
        }
        return null;
    
    }

    /**
         * 字段改名会让字段键悬空（关联取值的 matchField/refMatchField/valueField 存的是键名），运行期只表现为取不到值，
         * 因此编辑时按旧键反查字段计算引用，命中即拒绝；新增不涉及旧键。
         *
         * @param dto 待保存的字段
         */
    void assertFieldRenameUnreferenced(SysBizDataModelFieldDTO dto) {

        if (dto.getId() == null) {
            return;
        }
        var oldField = db.queryable(SysBizDataModelFieldEntity.class).whereById(dto.getId()).firstOrNull();
        if (oldField == null || oldField.getFieldKey().equals(dto.getFieldKey())) {
            return;
        }
        var oldModel = queryById(oldField.getModelId());
        if (oldModel == null) {
            return;
        }
        var refs = calcReferences(oldModel, oldField);
        AssertUtils.isEmpty(refs, "字段[" + oldField.getFieldKey() + "]被" + refs.size()
                + "处字段计算配置引用，改动字段名后这些配置将取不到值，请先解除关联取值引用");
    
    }

    RefTarget buildRefTarget(SysBizDataModelEntity model, @Nullable SysBizDataModelFieldEntity targetField) {

        var ownedKeys = new HashSet<String>();
        var ownedFieldIds = new HashSet<String>();
        var fieldKeyById = new HashMap<String, String>();
        db.queryable(SysBizDataModelFieldEntity.class).where(field -> field.modelId().eq(model.getId())).toList()
                .forEach(field -> {
                    ownedKeys.add(field.getFieldKey());
                    var idText = String.valueOf(field.getId());
                    ownedFieldIds.add(idText);
                    fieldKeyById.put(idText, field.getFieldKey());
                });
        var refFieldIds = new HashSet<String>();
        var refFieldKeys = new HashSet<String>();
        db.queryable(SysBizDataModelFieldEntity.class).where(field -> field.refModelId().eq(model.getId())).toList()
                .forEach(field -> {
                    refFieldIds.add(String.valueOf(field.getId()));
                    refFieldKeys.add(field.getFieldKey());
                });
        //子流程映射里本表字段以「子模型code$字段名」的合成键出现，整表映射以「子模型code$*」出现，各补一份供 MAPPING 档命中
        var compositeKeys = new LinkedHashSet<String>();
        ownedKeys.forEach(key -> {
            var composite = BizDesignSupport.compositeKeyOf(model, key);
            if (composite != null) {
                compositeKeys.add(composite);
            }
        });
        var wholeTable = BizDesignSupport.compositeKeyOf(model, MAPPING_WHOLE_TABLE_MARK);
        if (wholeTable != null) {
            compositeKeys.add(wholeTable);
        }
        return new RefTarget(model, targetField, ownedKeys, ownedFieldIds, fieldKeyById, refFieldIds, refFieldKeys, compositeKeys);
    
    }

    /**
         * 视图引用：走 {@code sys_biz_view_ref} 反向表
         * <p>替代原先「无投影无 where 全表捞 {@code sys_biz_view}，把两个 longtext 全读进堆再递归解析成 Map/List」的做法：
         * 那个查询在管理员每次点「删除字段」时都会触发，视图数量与 schema 体积一涨就是数百毫秒级的停顿加一次堆峰值。</p>
         */
    List<ModelRefViewDTO> viewReferences(RefTarget target) {

        var rows = queryViewRefRows(target);
        if (rows.isEmpty()) {
            return List.of();
        }
        //行按 (viewId, viewVersion) 分组：每个版本一组信号，逐版本判定后聚合命中版本。
        //HashMap 允许 null 键：null 版本是加列升级前的旧行，启动自愈会重建掉，查询侧不拒绝它
        var rowsByView = new HashMap<Long, Map<Integer, List<SysBizViewRefEntity>>>();
        rows.forEach(row -> rowsByView
                .computeIfAbsent(row.getViewId(), _ -> new HashMap<>())
                .computeIfAbsent(row.getViewVersion(), _ -> new ArrayList<>())
                .add(row));
        var signalsByVersionByView = new HashMap<Long, Map<Integer, RefSignalScanner.RefSignals>>();
        rowsByView.forEach((viewId, rowsByVersion) -> {
            var byVersion = new HashMap<Integer, RefSignalScanner.RefSignals>();
            rowsByVersion.forEach((version, viewRows) -> byVersion.put(version, BizDesignSupport.toSignals(viewRows)));
            signalsByVersionByView.put(viewId, byVersion);
        });
        //只按命中的 viewId 回表，并用 Fetcher 投影掉 schema/overrides 两个 longtext——这是原性能问题的根治点。
        //TreeMap 让结果按 viewId 升序，与旧实现的 orderBy(id asc) 一致，等价性比对才有稳定的行序
        var viewById = new TreeMap<Long, SysBizViewEntity>();
        db.queryable(SysBizViewEntity.class)
                .where(view -> view.id().in(signalsByVersionByView.keySet()))
                .orderBy(view -> view.id().asc())
                .select(view -> view.FETCHER.id().businessId().name().code().type().enable())
                .toList()
                .forEach(view -> viewById.put(view.getId(), view));
        var candidates = new ArrayList<ViewSignals>();
        //已逻辑删除的视图查不回来，对应信号行会在下次全量重建时随整表清空一并消失
        viewById.forEach((viewId, view) -> candidates.add(new ViewSignals(view, signalsByVersionByView.get(viewId))));
        return decideViewReferences(target, candidates);
    
    }

    /**
         * 按信号类型查反向表
         * <p>三类信号各查一次而不拼一个跨类型的 OR：只带 ref_value 的条件用不上
         * {@code idx_biz_view_ref_lookup(ref_kind, ref_value)} 的最左列，会退化成全表扫</p>
         */
    List<SysBizViewRefEntity> queryViewRefRows(RefTarget target) {

        var rows = new ArrayList<>(exactRefs(SysBizViewRefEntity.KIND_MODEL_ID, Set.of(String.valueOf(target.model().getId()))));
        var targetField = target.targetField();
        if (targetField == null) {//表级：字段ID只关心「指向本表的 OBJECT 字段」，字段名要同时覆盖本表字段与那些 OBJECT 字段
            //字段ID信号两类值：指向本表的 OBJECT 字段ID + 子表类组件整表绑定承载的子模型ID（即本表ID）
            var fieldIdValues = new HashSet<>(target.refFieldIds());
            fieldIdValues.add(String.valueOf(target.model().getId()));
            rows.addAll(exactRefs(SysBizViewRefEntity.KIND_FIELD_ID, fieldIdValues));
            var keys = new HashSet<>(target.refFieldKeys());
            keys.addAll(target.ownedKeys());
            rows.addAll(exactRefs(SysBizViewRefEntity.KIND_FIELD_KEY, keys));
        } else {//字段级：只关心本字段自己
            rows.addAll(exactRefs(SysBizViewRefEntity.KIND_FIELD_ID, Set.of(String.valueOf(targetField.getId()))));
            rows.addAll(exactRefs(SysBizViewRefEntity.KIND_FIELD_KEY, Set.of(targetField.getFieldKey())));
        }
        return rows;
    
    }

    /**
         * 按精确值查一类信号
         * <p>ref_value 在 MySQL 上是 CI collation，IN 查询会把大小写变体一并命中；这里按精确值再过一遍，
         * 与改造前 {@code Set.contains} 的口径逐字一致，也让等价性比对的差异清单不被 collation 噪音污染。
         * 数据库换成大小写敏感的 collation 时这层过滤是空操作，两种情况下结论都相同</p>
         */
    List<SysBizViewRefEntity> exactRefs(String refKind, Set<String> values) {

        if (values.isEmpty()) {
            return List.of();
        }
        return viewRefService.findRefs(refKind, values).stream()
                .filter(row -> values.contains(row.getRefValue()))
                .toList();
    
    }

    /**
         * 视图引用判定：新旧两种信号来源共用，等价性差异只可能出在「信号从哪来」，不会出在判定逻辑
         * <p>逐版本判定后把命中版本聚合成一行：refType/refDetail 取可信度最高的判定（同级取最高版本），
         * 版本明细聚合进 {@code versions}。</p>
         */
    List<ModelRefViewDTO> decideViewReferences(RefTarget target, List<ViewSignals> candidates) {

        var result = new ArrayList<ModelRefViewDTO>();
        for (var candidate : candidates) {
            var dto = aggregateViewReference(target, candidate.view(), candidate.signalsByVersion());
            if (dto != null) {
                result.add(dto);
            }
        }
        return result;
    
    }

    /**
         * 单视图的版本聚合：逐版本跑 {@link #decideOneViewReference}，至少一个版本命中才产出行
         * <p>迭代按版本升序（null 版本视为最前），可信度同级用「后来者覆盖」让最高版本赢得平局；
         * null 版本（加列升级前的旧行）命中只参与 refType/refDetail 竞争，不进 versions——它没有可信的版本号可显示。</p>
         *
         * @return 该视图的引用结果；全部版本都未命中时返回 null
         */
    @Nullable ModelRefViewDTO aggregateViewReference(RefTarget target, SysBizViewEntity view,
                                                             Map<Integer, RefSignalScanner.RefSignals> signalsByVersion) {

        RefDecision best = null;
        var versions = new ArrayList<Integer>();
        var orderedVersions = signalsByVersion.keySet().stream()
                .sorted(Comparator.nullsFirst(Comparator.naturalOrder())).toList();
        for (var version : orderedVersions) {
            var decision = decideOneViewReference(target, view, signalsByVersion.get(version));
            if (decision == null) {
                continue;
            }
            if (version != null) {
                versions.add(version);
            }
            if (best == null || BizDesignSupport.refTypeRank(decision.refType()) <= BizDesignSupport.refTypeRank(best.refType())) {
                best = decision;
            }
        }
        if (best == null) {
            return null;
        }
        versions.sort(Comparator.naturalOrder());
        return buildRefView(view, best.refType(), best.refDetail(), versions);
    
    }

    /**
         * 单视图单版本的引用判定（判定逻辑与旧实现零差异）
         * <p>判定顺序即可信度顺序：精确ID绑定（组件直接绑定/子表整表绑定） → 对象字段间接引用 → 同业务按字段名匹配</p>
         */
    @Nullable RefDecision decideOneViewReference(RefTarget target, SysBizViewEntity view,
                                                         RefSignalScanner.RefSignals signals) {

        var model = target.model();
        var targetField = target.targetField();
        var modelIdText = String.valueOf(model.getId());
        if (targetField == null) {//表级
            var bindsModel = signals.modelIds().contains(modelIdText);
            var bindsSubTable = signals.fieldIds().contains(modelIdText);
            var hitRefKeys = intersect(signals.fieldKeys(), target.refFieldKeys());
            var hitOwnedKeys = model.getBusinessId().equals(view.getBusinessId())
                    ? intersect(signals.fieldKeys(), target.ownedKeys()) : List.<String>of();
            if (bindsModel) {
                return new RefDecision(REF_TYPE_MODEL_BIND, "视图组件的数据模型ID指向本表");
            }
            if (bindsSubTable) {
                return new RefDecision(REF_TYPE_SUB_TABLE_BIND, "视图组件以整表方式绑定本表");
            }
            if (!hitRefKeys.isEmpty() || signals.fieldIds().stream().anyMatch(target.refFieldIds()::contains)) {
                return new RefDecision(REF_TYPE_OBJECT_REF,
                        "视图中的对象字段以本表为数据来源" + (hitRefKeys.isEmpty() ? "" : "：" + String.join("、", hitRefKeys)));
            }
            if (!hitOwnedKeys.isEmpty()) {
                return new RefDecision(REF_TYPE_SAME_BUSINESS, "命中本表字段：" + String.join("、", hitOwnedKeys));
            }
            return null;
        }
        //字段级
        if (signals.fieldIds().contains(String.valueOf(targetField.getId()))) {
            return new RefDecision(REF_TYPE_FIELD_ID, "视图组件的所属字段ID指向本字段");
        }
        if (signals.fieldKeys().contains(targetField.getFieldKey())
                && (signals.modelIds().contains(modelIdText) || model.getBusinessId().equals(view.getBusinessId()))) {
            return new RefDecision(REF_TYPE_FIELD_KEY, "视图中出现字段名[" + targetField.getFieldKey() + "]"
                    + (signals.modelIds().contains(modelIdText)
                    ? "，且组件直接绑定本表" : "（同业务视图，也可能是同名的自定义字段，请人工复核）"));
        }
        return null;
    
    }

    /**
         * 全表扫描所有视图并现场解析信号（主表当前内容 + 全部历史版本快照，按版本分组）——旧口径的信号来源，查询路径已不走它
         * <p>保留只为 {@link #rebuildViewRefs(boolean)} 的等价性比对：反向表替换全表扫是数据破坏级改动，
         * 而漏报不会报错，只会安静地少几行结果，后果是管理员据此误删正在使用的字段。
         * 必须留一个能一次性证明两者结论一致的手段，且它与新实现共用 {@link #decideViewReferences}，
         * 所以差异只可能出在「信号从哪来」这一处。</p>
         * <p>版本口径与 {@code BizViewRefService.rebuild} 一致：主表内容一组 + 与主表版本号不同的快照各一组，
         * 缺版本号或内容全空的来源跳过。</p>
         */
    List<ViewSignals> scanAllViewSignals() {

        var candidates = new ArrayList<ViewSignals>();
        for (var view : db.queryable(SysBizViewEntity.class).orderBy(v -> v.id().asc()).toList()) {
            var signalsByVersion = new HashMap<Integer, RefSignalScanner.RefSignals>();
            if (StringUtils.isNotEmpty(view.getSchema()) || StringUtils.isNotEmpty(view.getOverrides())) {
                signalsByVersion.put(view.getVersion(), RefSignalScanner.scanView(view.getSchema(), view.getOverrides()));
            }
            db.queryable(SysBizViewVersionEntity.class).where(v -> v.viewId().eq(view.getId())).toList()
                    .forEach(ver -> {
                        if (ver.getVersion() != null && !ver.getVersion().equals(view.getVersion())
                                && (StringUtils.isNotEmpty(ver.getSchema()) || StringUtils.isNotEmpty(ver.getOverrides()))) {
                            signalsByVersion.put(ver.getVersion(),
                                    RefSignalScanner.scanView(ver.getSchema(), ver.getOverrides()));
                        }
                    });
            candidates.add(new ViewSignals(view, signalsByVersion));
        }
        return candidates;
    
    }

    ViewRefRebuildResultDTO rebuildViewRefs(boolean compare) {

        var result = viewRefService.rebuildAll("管理员手动重建");
        contentKindService.markAll();
        if (compare) {
            result.getDiffs().addAll(compareViewReferences());
        }
        return result;
    
    }

    void rebuildWorkflowRefs() {

        workflowRefService.rebuildAll("管理员手动重建");
    
    }

    /**
         * 新旧两种信号来源的等价性比对：逐个模型跑一遍表级查询，再逐字段跑一遍字段级查询
         * <p>差异清单为空即等价。非空时每条形如「模型[X]字段[Y]：反向表漏报 → 视图Z[...] 引用方式 / 命中明细」，
         * 据此可判断是反向表缺行、多行，还是判定逻辑漂移。</p>
         * <p>刻意用独立的 {@code BIZ_VIEW_REF_REBUILD} 全局锁而不复用视图编辑锁：全量重建加比对可能是分钟级操作，
         * 占着编辑锁会让这段时间内所有视图保存失败。最坏情况是重建读到某视图的旧内容、随后该视图保存又重建一次，
         * per-view 的先删后插是幂等的，最终一致。</p>
         */
    List<String> compareViewReferences() {

        var diffs = new ArrayList<String>();
        //旧实现的信号来源只全表载入一次并复用：否则每个字段都要重扫一遍所有视图的 longtext，代价与改造前一样
        var fullScan = scanAllViewSignals();
        var models = db.queryable(SysBizDataModelEntity.class).orderBy(model -> model.id().asc()).toList();
        for (var model : models) {
            var base = buildRefTarget(model, null);
            compareOne(diffs, model.getName(), null, viewReferences(base), decideViewReferences(base, fullScan));
            var fields = db.queryable(SysBizDataModelFieldEntity.class)
                    .where(field -> field.modelId().eq(model.getId()))
                    .orderBy(field -> field.id().asc())
                    .toList();
            for (var field : fields) {
                //三个比对集合与表级查询完全相同，只有 targetField 变了，故复用 base 而不重查字段表
                var target = new RefTarget(model, field, base.ownedKeys(), base.ownedFieldIds(), base.fieldKeyById(),
                        base.refFieldIds(), base.refFieldKeys(), base.compositeKeys());
                compareOne(diffs, model.getName(), field.getFieldKey(),
                        viewReferences(target), decideViewReferences(target, fullScan));
            }
        }
        log.info("视图引用反向表等价性比对完成：模型{}个，差异{}条", models.size(), diffs.size());
        return diffs;
    
    }

    void compareOne(List<String> diffs, String modelName, @Nullable String fieldKey,
                            List<ModelRefViewDTO> byRefTable, List<ModelRefViewDTO> byFullScan) {

        var label = "模型[" + modelName + "]" + (fieldKey == null ? "" : "字段[" + fieldKey + "]");
        var newKeys = BizDesignSupport.refKeys(byRefTable);
        var oldKeys = BizDesignSupport.refKeys(byFullScan);
        oldKeys.stream().filter(key -> !newKeys.contains(key)).sorted()
                .forEach(key -> diffs.add(label + "：反向表漏报 → " + key));
        newKeys.stream().filter(key -> !oldKeys.contains(key)).sorted()
                .forEach(key -> diffs.add(label + "：反向表多报 → " + key));
    
    }

    /**
         * 工作流引用：走 {@code sys_biz_workflow_ref} 反向表，只查与模型同业务的流程
         * <p>信号由工作流保存/发布/编辑版本时重建（主表草稿 + 全部发布版本快照），查询只做索引反查，与版本数无关。
         * 跨业务的流程不查：流程绑定的是业务而非模型，跨业务只有同名字段的巧合，报出来全是噪音——
         * 反向表按 (refKind, refValue) 反查不带业务条件（字段名不是全局唯一的），同业务流程ID在这里二次过滤。</p>
         */
    List<ModelRefViewDTO> workflowReferences(RefTarget target) {

        var targetField = target.targetField();
        //按字段名匹配的候选集：字段级只看本字段；表级还要带上「指向本表的 OBJECT 字段名」与本模型编码
        //（子表整表级字段权限规则的目标写的是子模型 code，不是字段名）
        var nameKeys = new HashSet<String>();
        var fieldIdKeys = new HashSet<String>();
        if (targetField == null) {
            nameKeys.addAll(target.ownedKeys());
            nameKeys.addAll(target.refFieldKeys());
            //子流程映射中子表列写的是「子模型code$字段名」合成键，补整表合成键才能命中 MAPPING 档
            nameKeys.addAll(target.compositeKeys());
            if (StringUtils.isNotEmpty(target.model().getCode())) {
                nameKeys.add(target.model().getCode());
            }
            fieldIdKeys.addAll(target.ownedFieldIds());
        } else {
            nameKeys.add(targetField.getFieldKey());
            //字段级同理：该字段在子流程映射中的合成键形态（仅子表模型有）
            var composite = BizDesignSupport.compositeKeyOf(target.model(), targetField.getFieldKey());
            if (composite != null) {
                nameKeys.add(composite);
            }
            fieldIdKeys.add(String.valueOf(targetField.getId()));
        }
        var workflows = db.queryable(SysBizWorkflowEntity.class)
                .where(workflow -> workflow.businessId().eq(target.model().getBusinessId()))
                .orderBy(workflow -> workflow.id().asc())
                //version/published/definition 供聚合后判定「草稿与生效版本一致则吞掉冗余草稿标记」
                .select(workflow -> workflow.FETCHER.id().businessId().name().enable().version().published().definition())
                .toList();
        if (workflows.isEmpty()) {
            return List.of();
        }
        var workflowIds = Set.copyOf(workflows.stream().map(SysBizWorkflowEntity::getId).toList());
        //五档信号各查一次（与视图侧同款按类型分次查询，走 idx_biz_workflow_ref_lookup 最左列）
        var rows = new ArrayList<SysBizWorkflowRefEntity>();
        rows.addAll(workflowRefs(RefSource.FIELD_ID, fieldIdKeys));
        rows.addAll(workflowRefs(RefSource.PERM_KEY, nameKeys));
        rows.addAll(workflowRefs(RefSource.FORM_FIELD, nameKeys));
        rows.addAll(workflowRefs(RefSource.MAPPING, nameKeys));
        rows.addAll(workflowRefs(RefSource.EXPRESSION, nameKeys));
        var rowsByWorkflow = new HashMap<Long, Map<Integer, List<SysBizWorkflowRefEntity>>>();
        rows.forEach(row -> {
            if (!workflowIds.contains(row.getWorkflowId())) {
                return;
            }
            rowsByWorkflow
                    .computeIfAbsent(row.getWorkflowId(), _ -> new HashMap<>())
                    .computeIfAbsent(row.getRefVersion(), _ -> new ArrayList<>())
                    .add(row);
        });
        if (rowsByWorkflow.isEmpty()) {
            return List.of();
        }
        //TreeMap 让结果按 workflowId 升序，与视图侧结果排序口径一致；
        //只装入有信号行的工作流：反向表只收录命中信号的流程，无行流程没有任何引用结论，不参与聚合
        var workflowById = new TreeMap<Long, SysBizWorkflowEntity>();
        workflows.forEach(workflow -> {
            if (rowsByWorkflow.containsKey(workflow.getId())) {
                workflowById.put(workflow.getId(), workflow);
            }
        });
        var result = new ArrayList<ModelRefViewDTO>();
        workflowById.forEach((workflowId, workflow) -> {
            var dto = aggregateWorkflowReference(target, workflow, rowsByWorkflow.get(workflowId), nameKeys, fieldIdKeys);
            if (dto != null) {
                result.add(dto);
            }
        });
        return result;
    
    }

    /**
         * 按信号来源查工作流反向表（refKind=枚举名），并按精确值过滤掉 CI collation 的大小写变体，
         * 与视图侧 {@link #exactRefs} 同口径
         */
    List<SysBizWorkflowRefEntity> workflowRefs(RefSource source, Set<String> values) {

        if (values.isEmpty()) {
            return List.of();
        }
        return workflowRefService.findRefs(source.name(), values).stream()
                .filter(row -> values.contains(row.getRefValue()))
                .toList();
    
    }

    /**
         * 单工作流的版本聚合：逐版本跑 {@link #decideWorkflowReference}（判定逻辑与旧实现零差异），
         * 至少一个版本或草稿命中才产出行
         * <p>草稿（refVersion=null）没有版本号，命中记入 {@code draftHit} 而非 versions；
         * refType/refDetail 取可信度最高的判定，同级取最高版本（草稿视为最前，只有草稿命中时才用草稿的结论）。
         * 草稿与当前生效版本定义一致（无未发布修改）时草稿命中是版本快照的重复呈现，吞掉草稿标记，
         * 避免版本列出现「草稿」误导为存在待发布修改；草稿真有独立修改时保留警示。</p>
         *
         * @return 该工作流的引用结果；全部版本与草稿都未命中时返回 null
         */
    @Nullable ModelRefViewDTO aggregateWorkflowReference(RefTarget target, SysBizWorkflowEntity workflow,
                                                                 Map<Integer, List<SysBizWorkflowRefEntity>> rowsByVersion,
                                                                 Set<String> nameKeys, Set<String> fieldIdKeys) {

        RefDecision best = null;
        var versions = new ArrayList<Integer>();
        var draftHit = false;
        var orderedVersions = rowsByVersion.keySet().stream()
                .sorted(Comparator.nullsFirst(Comparator.naturalOrder())).toList();
        for (var version : orderedVersions) {
            var decision = decideWorkflowReference(target, BizDesignSupport.toWorkflowSignals(rowsByVersion.get(version)), nameKeys, fieldIdKeys);
            if (decision == null) {
                continue;
            }
            if (version == null) {
                draftHit = true;
            } else {
                versions.add(version);
            }
            if (best == null || BizDesignSupport.refTypeRank(decision.refType()) <= BizDesignSupport.refTypeRank(best.refType())) {
                best = decision;
            }
        }
        if (best == null) {
            return null;
        }
        versions.sort(Comparator.naturalOrder());
        if (draftHit && !versions.isEmpty() && !flowService.hasUnpublishedChanges(workflow.getId(), workflow.getVersion(),
                workflow.getPublished(), workflow.getDefinition())) {
            //草稿=生效版本：内容已被命中的版本快照完整代表，草稿标记冗余；versions 为空时保留（异常兜底宁可多报）
            draftHit = false;
        }
        return buildRefWorkflow(workflow, best.refType(), best.refDetail(), versions, draftHit);
    
    }

    /**
         * 工作流引用判定：一个流程只报一行，按可信度从高到低取第一个命中的来源
         * <p>一个流程可能同时以多种方式引用同一字段（表单里有一列、权限规则里也配了），只报可信度最高的那种，
         * 与视图侧「一行 = 一个引用者」的形状保持一致；命中明细里会列出全部相关节点名，定位信息不会丢。</p>
         */
    @Nullable RefDecision decideWorkflowReference(RefTarget target, FlowRefSignals signals,
                                                          Set<String> nameKeys, Set<String> fieldIdKeys) {

        //1. 精确ID命中：审批人字段就是本表字段，可直接采信
        var hitIds = BizDesignSupport.hitsOf(signals, RefSource.FIELD_ID, fieldIdKeys);
        if (!hitIds.isEmpty()) {
            var names = hitIds.stream().map(id -> target.fieldKeyById().getOrDefault(id, id)).sorted().toList();
            return new RefDecision(REF_TYPE_FLOW_FIELD_ID,
                    "节点[" + BizDesignSupport.nodesOf(signals, RefSource.FIELD_ID, hitIds) + "]的审批人取自本表字段["
                            + String.join("、", names) + "]");
        }
        //2. 字段权限规则：改名后规则匹配不上会静默失效（退回基础模式），后果最隐蔽
        var hitPerm = BizDesignSupport.hitsOf(signals, RefSource.PERM_KEY, nameKeys);
        if (!hitPerm.isEmpty()) {
            return new RefDecision(REF_TYPE_FLOW_FIELD_PERM,
                    "节点[" + BizDesignSupport.nodesOf(signals, RefSource.PERM_KEY, hitPerm) + "]的字段权限规则引用了["
                            + String.join("、", hitPerm) + "]" + FLOW_NAME_MATCH_CAVEAT);
        }
        //3. 表单字段
        var hitForm = BizDesignSupport.hitsOf(signals, RefSource.FORM_FIELD, nameKeys);
        if (!hitForm.isEmpty()) {
            return new RefDecision(REF_TYPE_FLOW_FORM_FIELD,
                    "节点[" + BizDesignSupport.nodesOf(signals, RefSource.FORM_FIELD, hitForm) + "]的表单字段包含["
                            + String.join("、", hitForm) + "]" + FLOW_NAME_MATCH_CAVEAT);
        }
        //4. 子流程参数映射
        var hitMapping = BizDesignSupport.hitsOf(signals, RefSource.MAPPING, nameKeys);
        if (!hitMapping.isEmpty()) {
            return new RefDecision(REF_TYPE_FLOW_MAPPING,
                    "节点[" + BizDesignSupport.nodesOf(signals, RefSource.MAPPING, hitMapping) + "]的子流程参数映射包含["
                            + String.join("、", hitMapping.stream().map(BizDesignSupport::displayFieldRef).toList())
                            + "]" + FLOW_NAME_MATCH_CAVEAT);
        }
        //5. 条件表达式文本匹配：不是语法解析，字符串字面量里的同名词也会命中，故排最后并单独标注
        var hitExpression = BizDesignSupport.expressionHits(signals, nameKeys);
        if (!hitExpression.keys().isEmpty()) {
            return new RefDecision(REF_TYPE_FLOW_EXPRESSION,
                    "节点[" + String.join("、", hitExpression.nodes()) + "]的条件表达式出现了字段名["
                            + String.join("、", hitExpression.keys()) + "]（表达式文本匹配，请人工复核）");
        }
        return null;
    
    }

    /**
         * 两个集合的交集（排序后返回，保证结果稳定便于比对）
         */
    List<String> intersect(Set<String> source, Set<String> target) {

        return source.stream().filter(target::contains).sorted().toList();
    
    }

    /**
         * 补齐引用结果的业务名与模块名
         * <p>只按命中的 businessId 加载业务，不再全表捞；模块整表加载用于回填名称（模块已取消层级，表行数少）</p>
         */
    void fillBusinessAndModule(List<ModelRefViewDTO> result) {

        if (result.isEmpty()) {
            return;
        }
        var businessIds = new HashSet<Long>();
        result.forEach(dto -> {
            if (dto.getBusinessId() != null) {
                businessIds.add(dto.getBusinessId());
            }
        });
        if (businessIds.isEmpty()) {
            return;
        }
        var businessById = new HashMap<Long, SysBusinessEntity>();
        db.queryable(SysBusinessEntity.class).where(business -> business.id().in(businessIds)).toList()
                .forEach(business -> businessById.put(business.getId(), business));
        var moduleById = new HashMap<Long, SysBizModuleEntity>();
        db.queryable(SysBizModuleEntity.class).toList().forEach(module -> moduleById.put(module.getId(), module));
        for (var dto : result) {
            var business = businessById.get(dto.getBusinessId());
            if (business == null) {
                continue;
            }
            dto.setBusinessName(business.getName());
            dto.setModuleId(business.getModuleId());
            var module = moduleById.get(business.getModuleId());
            dto.setModuleName(module == null ? null : module.getName());
        }
    
    }

    /**
         * 组装视图引用结果（命中版本由 {@link #aggregateViewReference} 聚合后传入）
         */
    ModelRefViewDTO buildRefView(SysBizViewEntity view, String refType, String refDetail, List<Integer> versions) {

        var dto = new ModelRefViewDTO();
        dto.setRefKind(REF_KIND_VIEW);
        dto.setViewId(view.getId());
        dto.setViewName(view.getName());
        dto.setViewCode(view.getCode());
        dto.setViewType(view.getType());
        dto.setViewEnable(view.getEnable());
        dto.setBusinessId(view.getBusinessId());
        dto.setRefType(refType);
        dto.setRefDetail(refDetail);
        dto.setVersions(versions);
        return dto;
    
    }

    /**
         * 组装工作流引用结果（{@code buildRefView} 的姊妹方法）
         * <p>viewId/viewName 复用为流程ID/流程名，viewCode/viewType 留空：前端按 refKind 分区展示，
         * 两套字段名会让每个分区都多一层判空</p>
         */
    ModelRefViewDTO buildRefWorkflow(SysBizWorkflowEntity workflow, String refType, String refDetail,
                                             List<Integer> versions, boolean draftHit) {

        var dto = new ModelRefViewDTO();
        dto.setRefKind(REF_KIND_WORKFLOW);
        dto.setViewId(workflow.getId());
        dto.setViewName(workflow.getName());
        dto.setViewEnable(workflow.getEnable());
        dto.setBusinessId(workflow.getBusinessId());
        dto.setRefType(refType);
        dto.setRefDetail(refDetail);
        dto.setVersions(versions);
        dto.setDraftHit(draftHit);
        return dto;
    
    }
}
