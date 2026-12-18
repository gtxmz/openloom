package com.openloom.core.service.impl.bizDesign;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateEntity;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateRefEntity;
import com.openloom.core.domain.bizDesign.SysBizViewEntity;
import com.openloom.core.domain.bizDesign.SysBizViewVersionEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowVersionEntity;
import com.openloom.core.domain.dypage.SysDynamicPageEntity;
import com.openloom.core.domain.dypage.SysDynamicPageVersionEntity;
import com.openloom.core.service.impl.dypage.DynamicPageRefScanner;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/**
 * 业务视图版本引用扫描器：找出「钉住某视图某版本」的流程 / 动态页面 / 业务视图定义
 * <p>版本钉住关系写在定义 JSON 里（{@code {code, version}} 对象），是一棵任意嵌套的组件树，
 * 没有反向表可用；先按 code 文本预筛再递归匹配，避免全量 JSON 解析。流程与视图按业务过滤
 * （视图 code 仅业务内唯一），动态页面全局共享，只能全量扫描。</p>
 */
@Component
public class BizViewVersionRefScanner {
    /**
     * 流程节点中引用视图的键名（旧格式直接存视图ID，新格式为 {code, version}）
     */
    private static final List<String> VIEW_ID_KEYS = List.of("pcView", "mobileView");

    @Inject
    protected EasyEntityQuery db;
    @Inject
    protected DynamicPageRefScanner dynamicPageRefScanner;

    /**
     * 查找引用指定视图版本的配置
     *
     * @param businessId    视图所属业务ID
     * @param viewCode      视图编码
     * @param version       版本号
     * @param excludeViewId 待删除版本的视图ID（排除该版本行自身）
     * @return 引用方描述（来源 + 名称 + 当前定义/版本），空列表表示无引用
     */
    public List<String> findReferences(Long businessId, String viewCode, Integer version, Long excludeViewId) {
        var result = new ArrayList<String>();
        if (StringUtils.isEmpty(viewCode) || version == null) {
            return result;
        }
        collectFromWorkflows(businessId, viewCode, version, result);
        collectFromViews(businessId, viewCode, version, excludeViewId, result);
        collectFromPages(viewCode, version, result);
        return result;
    }

    /**
     * 查找引用了整个视图（忽略版本）的配置：派生视图 / 工作流 / 打印模板绑定 / 动态页面 / 其他视图定义
     * <p>整视图删除会带走全部版本，任一版本的引用都算阻断；视图定义与工作流同时兼容新格式
     * {@code {code}} 与旧格式的裸视图ID（裸ID只在节点视图键名下识别，避免普通文本误判）。</p>
     *
     * @param businessId 视图所属业务ID
     * @param viewId     视图ID
     * @param viewCode   视图编码
     * @return 引用方描述，空列表表示无引用
     */
    public List<String> findWholeViewReferences(Long businessId, Long viewId, String viewCode) {
        var result = new ArrayList<String>();
        if (viewId == null) {
            return result;
        }
        collectDerivedViews(viewId, result);
        collectWholeFromWorkflows(businessId, viewId, viewCode, result);
        collectFromPrintTemplates(viewId, result);
        result.addAll(dynamicPageRefScanner.findViewReferences(viewCode, viewId));
        collectWholeFromViews(businessId, viewId, viewCode, result);
        return result;
    }

    /**
     * 扫描以目标视图为基础视图的派生视图
     *
     * @param viewId 目标视图ID
     * @param result 引用方描述
     */
    private void collectDerivedViews(Long viewId, List<String> result) {
        var names = db.queryable(SysBizViewEntity.class)
                .where(v -> v.baseViewId().eq(viewId))
                .select(v -> v.FETCHER.name())
                .toList().stream().map(SysBizViewEntity::getName).toList();
        names.forEach(name -> result.add("派生视图【" + name + "】"));
    }

    /**
     * 扫描流程当前定义与历史版本中的整视图引用
     *
     * @param businessId 视图所属业务ID
     * @param viewId     目标视图ID
     * @param viewCode   目标视图编码
     * @param result     引用方描述
     */
    private void collectWholeFromWorkflows(Long businessId, Long viewId, String viewCode, List<String> result) {
        if (businessId == null) {
            return;
        }
        var workflows = db.queryable(SysBizWorkflowEntity.class)
                .where(w -> w.businessId().eq(businessId))
                .toList();
        var byId = new HashMap<Long, SysBizWorkflowEntity>();
        for (var workflow : workflows) {
            byId.put(workflow.getId(), workflow);
            if (hitViewRef(workflow.getDefinition(), viewId, viewCode)) {
                result.add("工作流【" + workflow.getName() + "】当前定义");
            }
        }
        if (byId.isEmpty()) {
            return;
        }
        var versions = db.queryable(SysBizWorkflowVersionEntity.class)
                .where(v -> v.workflowId().in(byId.keySet()))
                .toList();
        for (var verRow : versions) {
            var workflow = byId.get(verRow.getWorkflowId());
            if (workflow != null && hitViewRef(verRow.getDefinition(), viewId, viewCode)) {
                result.add("工作流【" + workflow.getName() + "】版本 v" + verRow.getVersion());
            }
        }
    }

    /**
     * 扫描启用的打印模板绑定（引用类型 VIEW）
     *
     * @param viewId 目标视图ID
     * @param result 引用方描述
     */
    private void collectFromPrintTemplates(Long viewId, List<String> result) {
        var templateIds = db.queryable(SysBizPrintTemplateRefEntity.class)
                .where(r -> r.refType().eq(SysBizPrintTemplateRefEntity.REF_TYPE_VIEW))
                .where(r -> r.refId().eq(String.valueOf(viewId)))
                .where(r -> r.enable().eq(true))
                .select(r -> r.FETCHER.templateId())
                .toList().stream().map(SysBizPrintTemplateRefEntity::getTemplateId).toList();
        if (templateIds.isEmpty()) {
            return;
        }
        var names = db.queryable(SysBizPrintTemplateEntity.class)
                .where(t -> t.id().in(templateIds))
                .select(t -> t.FETCHER.name())
                .toList().stream().map(SysBizPrintTemplateEntity::getName).toList();
        names.forEach(name -> result.add("打印模板【" + name + "】"));
    }

    /**
     * 扫描同业务其他视图的当前内容与历史版本（排除目标视图自身及其全部版本行）
     *
     * @param businessId 视图所属业务ID
     * @param viewId     目标视图ID
     * @param viewCode   目标视图编码
     * @param result     引用方描述
     */
    private void collectWholeFromViews(Long businessId, Long viewId, String viewCode, List<String> result) {
        if (businessId == null) {
            return;
        }
        var views = db.queryable(SysBizViewEntity.class)
                .where(v -> v.businessId().eq(businessId))
                .toList();
        var byId = new HashMap<Long, SysBizViewEntity>();
        for (var view : views) {
            byId.put(view.getId(), view);
            if (Objects.equals(view.getId(), viewId)) {
                continue;
            }
            if (hitViewRef(view.getSchema(), viewId, viewCode) || hitViewRef(view.getOverrides(), viewId, viewCode)) {
                result.add("业务视图【" + view.getName() + "】当前内容");
            }
        }
        if (byId.isEmpty()) {
            return;
        }
        var versions = db.queryable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().in(byId.keySet()))
                .toList();
        for (var verRow : versions) {
            if (Objects.equals(verRow.getViewId(), viewId)) {
                continue;
            }
            var view = byId.get(verRow.getViewId());
            if (view != null && (hitViewRef(verRow.getSchema(), viewId, viewCode)
                    || hitViewRef(verRow.getOverrides(), viewId, viewCode))) {
                result.add("业务视图【" + view.getName() + "】版本 v" + verRow.getVersion());
            }
        }
    }

    /**
     * 判断定义 JSON 是否引用目标视图（忽略版本）：新格式按 {@code code} 匹配，
     * 旧格式裸视图ID只在节点视图键名下识别
     *
     * @param json     定义JSON
     * @param viewId   目标视图ID
     * @param viewCode 目标视图编码
     * @return true=存在引用
     */
    static boolean hitViewRef(String json, Long viewId, String viewCode) {
        if (StringUtils.isEmpty(json) || viewId == null) {
            return false;
        }
        if ((viewCode == null || !json.contains(viewCode)) && !json.contains(String.valueOf(viewId))) {
            return false;
        }
        Object root;
        try {
            root = JsonUtils.deserialize(json);
        } catch (Exception e) {
            //脏定义不阻断删除判断：解析不了的内容也无法渲染成视图引用
            return false;
        }
        return hitViewRefNode(root, viewId, viewCode);
    }

    /**
     * 递归匹配整视图引用
     *
     * @param node     JSON节点
     * @param viewId   目标视图ID
     * @param viewCode 目标视图编码
     * @return true=命中
     */
    private static boolean hitViewRefNode(Object node, Long viewId, String viewCode) {
        if (node instanceof java.util.Map<?, ?> map) {
            if (viewCode != null && viewCode.equals(map.get("code"))) {
                return true;
            }
            for (String key : VIEW_ID_KEYS) {
                if (idEquals(map.get(key), viewId)) {
                    return true;
                }
            }
            for (var value : map.values()) {
                if (hitViewRefNode(value, viewId, viewCode)) {
                    return true;
                }
            }
        } else if (node instanceof List<?> list) {
            for (var item : list) {
                if (hitViewRefNode(item, viewId, viewCode)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 判断JSON配置值与目标ID相等（数字或纯数字字符串）
     *
     * @param value JSON原始值
     * @param id    目标ID
     * @return true=相等
     */
    private static boolean idEquals(Object value, Long id) {
        if (value instanceof Number number) {
            return id.equals(number.longValue());
        }
        if (value instanceof String text) {
            try {
                return id.equals(Long.valueOf(text.trim()));
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    /**
     * 扫描流程当前定义与历史版本快照
     */
    private void collectFromWorkflows(Long businessId, String code, int version, List<String> result) {
        if (businessId == null) {
            return;
        }
        var workflows = db.queryable(SysBizWorkflowEntity.class)
                .where(w -> w.businessId().eq(businessId))
                .toList();
        var byId = new HashMap<Long, SysBizWorkflowEntity>();
        for (var workflow : workflows) {
            byId.put(workflow.getId(), workflow);
            if (hit(workflow.getDefinition(), code, version)) {
                result.add("工作流【" + workflow.getName() + "】当前定义");
            }
        }
        if (byId.isEmpty()) {
            return;
        }
        var versions = db.queryable(SysBizWorkflowVersionEntity.class)
                .where(v -> v.workflowId().in(byId.keySet()))
                .toList();
        for (var verRow : versions) {
            var workflow = byId.get(verRow.getWorkflowId());
            if (workflow != null && hit(verRow.getDefinition(), code, version)) {
                result.add("工作流【" + workflow.getName() + "】版本 v" + verRow.getVersion());
            }
        }
    }

    /**
     * 扫描业务视图当前内容与历史版本；跳过待删除的版本行自身
     */
    private void collectFromViews(Long businessId, String code, int version, Long excludeViewId, List<String> result) {
        if (businessId == null) {
            return;
        }
        var views = db.queryable(SysBizViewEntity.class)
                .where(v -> v.businessId().eq(businessId))
                .toList();
        var byId = new HashMap<Long, SysBizViewEntity>();
        for (var view : views) {
            byId.put(view.getId(), view);
            if (hit(view.getSchema(), code, version) || hit(view.getOverrides(), code, version)) {
                result.add("业务视图【" + view.getName() + "】当前内容");
            }
        }
        if (byId.isEmpty()) {
            return;
        }
        var versions = db.queryable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().in(byId.keySet()))
                .toList();
        for (var verRow : versions) {
            if (Objects.equals(verRow.getViewId(), excludeViewId) && Objects.equals(verRow.getVersion(), version)) {
                continue;
            }
            var view = byId.get(verRow.getViewId());
            if (view != null && (hit(verRow.getSchema(), code, version) || hit(verRow.getOverrides(), code, version))) {
                result.add("业务视图【" + view.getName() + "】版本 v" + verRow.getVersion());
            }
        }
    }

    /**
     * 扫描动态页面当前内容与历史版本（页面无业务归属，全量扫描）
     */
    private void collectFromPages(String code, int version, List<String> result) {
        var pages = db.queryable(SysDynamicPageEntity.class).toList();
        var nameById = new HashMap<Long, String>();
        for (var page : pages) {
            nameById.put(page.getId(), page.getName());
            if (!Boolean.TRUE.equals(page.getIsDir()) && hit(page.getSchema(), code, version)) {
                result.add("动态页面【" + page.getName() + "】当前定义");
            }
        }
        if (nameById.isEmpty()) {
            return;
        }
        var versions = db.queryable(SysDynamicPageVersionEntity.class)
                .where(v -> v.pageId().in(nameById.keySet()))
                .toList();
        for (var verRow : versions) {
            var name = nameById.get(verRow.getPageId());
            if (name != null && hit(verRow.getSchema(), code, version)) {
                result.add("动态页面【" + name + "】版本 v" + verRow.getVersion());
            }
        }
    }

    /**
     * 判断定义 JSON 中是否存在钉住目标视图版本的引用（空内容或非法 JSON 视为未引用）
     *
     * @param json    定义JSON
     * @param code    目标视图编码
     * @param version 目标版本号
     * @return true=存在引用
     */
    static boolean hit(String json, String code, int version) {
        if (StringUtils.isEmpty(json) || !json.contains(code)) {
            return false;
        }
        Object root;
        try {
            root = JsonUtils.deserialize(json);
        } catch (Exception e) {
            //脏定义不阻断删除判断：解析不了的内容也无法渲染成视图引用
            return false;
        }
        return hitNode(root, code, version);
    }

    /**
     * 递归 JSON 树匹配 {@code {code, version}} 引用
     *
     * @param node    当前JSON节点
     * @param code    目标视图编码
     * @param version 目标版本号
     * @return true=命中
     */
    static boolean hitNode(Object node, String code, int version) {
        if (node instanceof java.util.Map<?, ?> map) {
            if (code.equals(map.get("code")) && map.get("version") instanceof Number number
                    && number.intValue() == version) {
                return true;
            }
            for (var value : map.values()) {
                if (hitNode(value, code, version)) {
                    return true;
                }
            }
        } else if (node instanceof List<?> list) {
            for (var item : list) {
                if (hitNode(item, code, version)) {
                    return true;
                }
            }
        }
        return false;
    }
}
