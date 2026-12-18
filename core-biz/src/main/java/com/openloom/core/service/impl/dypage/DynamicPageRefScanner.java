package com.openloom.core.service.impl.dypage;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dypage.DynamicPageComponents;
import com.openloom.core.domain.dypage.SysDynamicPageEntity;
import com.openloom.core.domain.dypage.SysDynamicPageVersionEntity;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 动态页面引用扫描器：找出引用指定业务或指定业务视图的动态页面。
 * <p>页面无业务归属，只能全量扫描；当前内容、草稿、历史版本三态都算引用。
 * schema 为长文本且无索引，先按目标文本预筛再解析组件树。</p>
 */
@Component
public class DynamicPageRefScanner {
    /**
     * 页面组件 props 中引用工作流的键名
     */
    private static final List<String> WORKFLOW_REF_KEYS = List.of("workflowId", "editWorkflowId", "deleteWorkflowId");

    @Inject
    protected EasyEntityQuery db;

    /**
     * 查找引用指定业务的动态页面：组件绑定该业务，或绑定该业务的工作流/视图
     *
     * @param businessId  业务ID
     * @param viewCodes   该业务的视图编码集合（页面 detailView 引用）
     * @param workflowIds 该业务的工作流ID集合（页面 workflowId/editWorkflowId/deleteWorkflowId 引用）
     * @return 页面清单（「动态页面【名称】」，去重保序）
     */
    public List<String> findBusinessReferences(Long businessId, Set<String> viewCodes, Set<Long> workflowIds) {
        if (businessId == null) {
            return List.of();
        }
        return scanPages(json -> hitBusiness(json, businessId, viewCodes, workflowIds));
    }

    /**
     * 查找引用指定业务视图的动态页面（忽略版本号：任一版本的引用都算）
     *
     * @param viewCode 视图编码
     * @param viewId   视图ID（兼容只存裸ID的旧配置）
     * @return 页面清单（「动态页面【名称】」，去重保序）
     */
    public List<String> findViewReferences(String viewCode, Long viewId) {
        return scanPages(json -> hitView(json, viewCode, viewId));
    }

    /**
     * 扫描全部页面（当前内容 + 草稿 + 历史版本），命中即记录页面名称
     *
     * @param hit 单个定义JSON的命中判定
     * @return 页面清单（「动态页面【名称】」，去重保序）
     */
    private List<String> scanPages(Predicate<String> hit) {
        var names = new LinkedHashSet<String>();
        var pages = db.queryable(SysDynamicPageEntity.class).toList();
        var pageById = new HashMap<Long, SysDynamicPageEntity>();
        for (var page : pages) {
            if (Boolean.TRUE.equals(page.getIsDir())) {
                continue;
            }
            pageById.put(page.getId(), page);
            if (hit.test(page.getSchema()) || hit.test(page.getDraftSchema())) {
                names.add(page.getName());
            }
        }
        if (pageById.isEmpty()) {
            return List.of();
        }
        var versions = db.queryable(SysDynamicPageVersionEntity.class).toList();
        for (var ver : versions) {
            var page = pageById.get(ver.getPageId());
            if (page != null && hit.test(ver.getSchema())) {
                names.add(page.getName());
            }
        }
        return names.stream().map(name -> "动态页面【" + name + "】").toList();
    }

    /**
     * 判断页面定义是否引用目标业务
     *
     * @param json        页面定义JSON
     * @param businessId  业务ID
     * @param viewCodes   该业务的视图编码集合
     * @param workflowIds 该业务的工作流ID集合
     * @return true=命中引用
     */
    private static boolean hitBusiness(String json, Long businessId, Set<String> viewCodes, Set<Long> workflowIds) {
        if (StringUtils.isEmpty(json)) {
            return false;
        }
        //文本预筛：业务ID、视图编码、工作流ID 一个都搜不到时不解析组件树
        var text = json;
        var maybeHit = text.contains(String.valueOf(businessId))
                || viewCodes.stream().anyMatch(text::contains)
                || workflowIds.stream().anyMatch(id -> text.contains(String.valueOf(id)));
        if (!maybeHit) {
            return false;
        }
        Object root = parse(json);
        if (!(root instanceof Map<?, ?> map)) {
            return false;
        }
        final boolean[] hit = {false};
        DynamicPageComponents.walk(map.get("components"), comp -> {
            if (hit[0] || !(comp.get("props") instanceof Map<?, ?> props)) {
                return;
            }
            if (idEquals(props.get("businessId"), businessId)) {
                hit[0] = true;
                return;
            }
            for (String key : WORKFLOW_REF_KEYS) {
                var refId = toLong(props.get(key));
                if (refId != null && workflowIds.contains(refId)) {
                    hit[0] = true;
                    return;
                }
            }
            Object detailView = props.get("detailView");
            if (detailView instanceof Map<?, ?> ref && ref.get("code") instanceof String code
                    && viewCodes.contains(code)) {
                hit[0] = true;
            }
        });
        return hit[0];
    }

    /**
     * 判断页面定义是否引用目标视图（detailView 的 {code} 或旧格式裸视图ID）
     *
     * @param json     页面定义JSON
     * @param viewCode 视图编码
     * @param viewId   视图ID
     * @return true=命中引用
     */
    private static boolean hitView(String json, String viewCode, Long viewId) {
        if (StringUtils.isEmpty(json)) {
            return false;
        }
        var hasCode = viewCode != null && json.contains(viewCode);
        var hasId = viewId != null && json.contains(String.valueOf(viewId));
        if (!hasCode && !hasId) {
            return false;
        }
        return hitViewNode(parse(json), viewCode, viewId);
    }

    /**
     * 递归匹配 detailView 引用
     *
     * @param node     JSON节点
     * @param viewCode 视图编码
     * @param viewId   视图ID
     * @return true=命中
     */
    private static boolean hitViewNode(Object node, String viewCode, Long viewId) {
        if (node instanceof Map<?, ?> map) {
            Object detailView = map.get("detailView");
            if (detailView instanceof Map<?, ?> ref) {
                if (viewCode != null && viewCode.equals(ref.get("code"))) {
                    return true;
                }
            } else if (idEquals(detailView, viewId)) {
                return true;
            }
            for (var value : map.values()) {
                if (hitViewNode(value, viewCode, viewId)) {
                    return true;
                }
            }
        } else if (node instanceof List<?> list) {
            for (var item : list) {
                if (hitViewNode(item, viewCode, viewId)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 解析JSON（脏内容视为未引用）
     *
     * @param json JSON文本
     * @return 解析结果；失败返回 null
     */
    private static Object parse(String json) {
        try {
            return JsonUtils.deserialize(json);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 判断JSON配置值与目标ID相等（数字或纯数字字符串，其他形态不参与比较）
     *
     * @param value JSON原始值
     * @param id    目标ID
     * @return true=相等
     */
    private static boolean idEquals(Object value, Long id) {
        return id != null && id.equals(toLong(value));
    }

    /**
     * 把JSON中的ID配置值解析为Long
     *
     * @param value JSON原始值
     * @return ID；空值或非ID形态时返回 null
     */
    private static Long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            try {
                return Long.valueOf(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
