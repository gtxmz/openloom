package com.openloom.core.service.impl.bizDesign;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.ContentKind;
import com.openloom.core.domain.bizDesign.ContentSignalScanner;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizDesign.SysBizViewEntity;
import com.openloom.core.domain.bizDesign.SysBizViewVersionEntity;
import com.openloom.core.service.bizDesign.IBizContentKindService;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.validation.annotation.Valid;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 内容型字段标记的维护（反推自视图 schema/overrides 的组件字段绑定，单调置位）
 * <p>不继承 {@code BaseService}：与 {@link BizViewRefService} 同理由——标记维护与引用表重建同点同事务，
 * 统一走 {@link DbUtils#getEasyEntityQuery()} 现取现用。</p>
 * <p>标记单调置位（仅在 content_kind 为 null 时写入）：组件移除没有可靠的删除信号，且存量内容未清洗，
 * 取消标记会让旧内容在下次编辑时以纯文本口径放行，恢复 XSS 面。</p>
 */
@Component
@Valid
@Slf4j
public class BizContentKindService implements IBizContentKindService {
    /**
     * 承载内容型内容的字段类型：仅文本类字段参与打标（内容组件只能绑定到它们）
     */
    private static final List<String> CONTENT_FIELD_TYPES = List.of(BizDesignFieldConstants.FIELD_TYPE_TEXT, "LONG_TEXT");
    /**
     * 全量回填时每批扫描的行数：视图行含 schema/overrides 两个 longtext，批量取太大等于把它们全捞进堆
     */
    private static final int SCAN_BATCH = 50;

    @Override
    public void markForView(Long businessId, String schema, String overrides) {
        if (businessId == null) {
            return;
        }
        var bindings = ContentSignalScanner.scanView(schema, overrides);
        if (bindings.isEmpty()) {
            return;
        }
        var db = DbUtils.getEasyEntityQuery();
        //弱信号（仅 field 名）不限定业务会跨业务过标：同名键可能来自无关配置，两类信号都收敛在本业务的模型内
        var modelIds = db.queryable(SysBizDataModelEntity.class)
                .where(model -> model.businessId().eq(businessId))
                .toList().stream().map(SysBizDataModelEntity::getId).collect(Collectors.toSet());
        if (modelIds.isEmpty()) {
            return;
        }
        var htmlFieldIds = new HashSet<Long>();
        var mdFieldIds = new HashSet<Long>();
        var htmlFieldKeys = new HashSet<String>();
        var mdFieldKeys = new HashSet<String>();
        collect(bindings, htmlFieldIds, mdFieldIds, htmlFieldKeys, mdFieldKeys);
        //精确信号（字段ID）与弱信号（字段名）分别查字段，合并去重后统一判定最终标记
        var fieldsById = new HashMap<Long, SysBizDataModelFieldEntity>();
        var allIds = new HashSet<>(htmlFieldIds);
        allIds.addAll(mdFieldIds);
        if (!allIds.isEmpty()) {
            db.queryable(SysBizDataModelFieldEntity.class)
                    .where(field -> field.id().in(allIds))
                    .where(field -> field.type().in(CONTENT_FIELD_TYPES))
                    .where(field -> field.modelId().in(modelIds))
                    .toList().forEach(field -> fieldsById.put(field.getId(), field));
        }
        var allKeys = new HashSet<>(htmlFieldKeys);
        allKeys.addAll(mdFieldKeys);
        if (!allKeys.isEmpty()) {
            db.queryable(SysBizDataModelFieldEntity.class)
                    .where(field -> field.fieldKey().in(allKeys))
                    .where(field -> field.type().in(CONTENT_FIELD_TYPES))
                    .where(field -> field.modelId().in(modelIds))
                    .toList().forEach(field -> fieldsById.putIfAbsent(field.getId(), field));
        }
        if (fieldsById.isEmpty()) {
            return;
        }
        var htmlIds = new HashSet<Long>();
        var mdIds = new HashSet<Long>();
        for (var field : fieldsById.values()) {
            if (htmlFieldIds.contains(field.getId()) || htmlFieldKeys.contains(field.getFieldKey())) {
                htmlIds.add(field.getId());
            } else {
                mdIds.add(field.getId());
            }
        }
        //先 HTML 后 MARKDOWN：配合「仅 content_kind 为 null 时写入」的单调置位，同字段冲突时 HTML 口径先落
        markFields(db, htmlIds, ContentKind.HTML);
        markFields(db, mdIds, ContentKind.MARKDOWN);
    }

    @Override
    public void markAll() {
        var db = DbUtils.getEasyEntityQuery();
        //当前视图：游标分批，单行失败（脏JSON等）不中断整体
        var viewCount = 0;
        long lastViewId = 0;
        while (true) {
            Long cursor = lastViewId;
            var views = db.queryable(SysBizViewEntity.class)
                    .where(view -> view.id().gt(cursor))
                    .orderBy(view -> view.id().asc())
                    .limit(0, SCAN_BATCH).toList();
            if (ListUtils.isEmpty(views)) {
                break;
            }
            lastViewId = views.getLast().getId();
            for (var view : views) {
                markQuietly(view.getBusinessId(), view.getSchema(), view.getOverrides());
                viewCount++;
            }
        }
        //历史版本：版本行不带业务ID，按批取 viewId 反查视图取业务；所属视图已删除的版本无法定位业务，跳过
        var versionCount = 0;
        long lastVersionId = 0;
        while (true) {
            Long cursor = lastVersionId;
            var versions = db.queryable(SysBizViewVersionEntity.class)
                    .where(version -> version.id().gt(cursor))
                    .orderBy(version -> version.id().asc())
                    .limit(0, SCAN_BATCH).toList();
            if (ListUtils.isEmpty(versions)) {
                break;
            }
            lastVersionId = versions.getLast().getId();
            var viewIds = versions.stream().map(SysBizViewVersionEntity::getViewId).collect(Collectors.toSet());
            var businessByView = db.queryable(SysBizViewEntity.class)
                    .where(view -> view.id().in(viewIds)).toList().stream()
                    .collect(Collectors.toMap(SysBizViewEntity::getId, SysBizViewEntity::getBusinessId, (a, _) -> a));
            for (var version : versions) {
                var businessId = businessByView.get(version.getViewId());
                if (businessId == null) {
                    continue;
                }
                markQuietly(businessId, version.getSchema(), version.getOverrides());
                versionCount++;
            }
        }
        log.info("内容型字段标记全量回填完成：扫描视图{}个、历史版本{}个", viewCount, versionCount);
    }

    /**
     * 把扫描出的绑定按内容类型分拣成字段ID组与字段名组
     * <p>fieldId 解析失败（非纯数字，子表类组件承载的是子模型ID）时回退 field 弱信号，
     * 避免同一节点两个信号都有而精确信号不可用时漏收集。</p>
     *
     * @param bindings      扫描结果
     * @param htmlFieldIds  HTML 类型的字段ID组（输出）
     * @param mdFieldIds    MARKDOWN 类型的字段ID组（输出）
     * @param htmlFieldKeys HTML 类型的字段名组（输出）
     * @param mdFieldKeys   MARKDOWN 类型的字段名组（输出）
     */
    private static void collect(List<ContentSignalScanner.ContentBinding> bindings, Set<Long> htmlFieldIds,
                                Set<Long> mdFieldIds, Set<String> htmlFieldKeys, Set<String> mdFieldKeys) {
        for (var binding : bindings) {
            var html = binding.kind() == ContentKind.HTML;
            var parsed = false;
            if (binding.fieldId() != null) {
                try {
                    (html ? htmlFieldIds : mdFieldIds).add(Long.valueOf(binding.fieldId()));
                    parsed = true;
                } catch (NumberFormatException ignored) {
                    //非纯数字不是字段ID信号
                }
            }
            if (!parsed && binding.fieldKey() != null) {
                (html ? htmlFieldKeys : mdFieldKeys).add(binding.fieldKey());
            }
        }
    }

    /**
     * 单调置位：仅对尚未标记的字段写入内容类型（幂等，重复保存/回填不会覆盖已有标记）
     *
     * @param db       实体查询器
     * @param fieldIds 目标字段ID集合（为空时不发 SQL）
     * @param kind     内容类型
     */
    private static void markFields(EasyEntityQuery db, Set<Long> fieldIds, ContentKind kind) {
        if (fieldIds.isEmpty()) {
            return;
        }
        db.updatable(SysBizDataModelFieldEntity.class)
                .setColumns(field -> field.contentKind().set(kind.name()))
                .where(field -> field.id().in(fieldIds))
                .where(field -> field.contentKind().isNull())
                .executeRows();
    }

    /**
     * 回填单行：失败只记日志不抛异常（单行 JSON 损坏不应让整个回填任务失败）
     *
     * @param businessId 业务ID
     * @param schema     视图结构JSON
     * @param overrides  覆盖配置JSON
     */
    private void markQuietly(Long businessId, String schema, String overrides) {
        try {
            markForView(businessId, schema, overrides);
        } catch (Throwable e) {
            log.warn("内容型字段标记回填失败（业务[{}]），该来源的标记可能漏报，可重试 /bizDesign/rebuildViewRefs", businessId, e);
        }
    }
}
