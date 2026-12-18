package com.openloom.core.domain.bizDesign;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 内容信号扫描器：从视图 schema/overrides 的 JSON 结构里收集「内容型组件绑定了哪个模型字段」
 * <p>与 {@link RefSignalScanner} 的按「键名约定」收集不同，本扫描器按「组件类型 + 绑定键」配对收集：
 * 只有 {@link ContentKindRegistry} 登记的组件类型所在节点上携带的 modelFieldId/field 才是内容信号，
 * 普通组件上的同名键不参与，避免无关配置把字段误标成内容型。</p>
 * <p>绑定键与组件类型不在同一节点上的结构（设计器当前不会产生）会被漏收：漏收的字段靠渲染端收口兜底，
 * 误收则会让普通字段被错误净化，故取保守口径。注册表变更（新增内容型组件）后，
 * 存量视图的标记由 {@code /bizDesign/rebuildViewRefs} 全量回填补齐。</p>
 */
public class ContentSignalScanner {
    private ContentSignalScanner() {
    }

    /**
     * 视图 JSON 中扫描出的内容绑定信号
     *
     * @param kind     内容类型（不会为 NONE）
     * @param fieldId  组件上 modelFieldId 承载的字段ID（纯数字字符串；非数字或缺失时为 null）
     * @param fieldKey 组件上 field 承载的字段名（缺失时为 null）
     */
    public record ContentBinding(ContentKind kind, String fieldId, String fieldKey) {
    }

    /**
     * 扫描视图的 schema 与 overrides（普通视图的增量结构一并扫描），收集内容绑定
     *
     * @param jsons 待扫描的 JSON 文本，可为 null 或空串（跳过）
     * @return 内容绑定列表（同一字段被多个组件绑定时会出现多条，由调用方去重）
     */
    public static List<ContentBinding> scanView(String... jsons) {
        var bindings = new ArrayList<ContentBinding>();
        if (jsons != null) {
            for (var json : jsons) {
                walk(JsonUtils.deserialize(json), bindings);
            }
        }
        return bindings;
    }

    /**
     * 深度遍历 JSON 结构，按「组件类型 + 绑定键」配对收集内容信号
     * <p>只认注册表命中的 type 所在节点上的 modelFieldId 与 field，且值必须是非空字符串
     * （数字/布尔/null 不是设计器写入的绑定值）；两个绑定键都缺失的节点（纯静态展示组件）不产生信号。</p>
     *
     * @param node     当前遍历节点（Map/List/标量）
     * @param bindings 收集结果累积列表
     */
    private static void walk(Object node, List<ContentBinding> bindings) {
        if (node instanceof Map<?, ?> map) {
            if (map.get("type") instanceof String type) {
                var kind = ContentKindRegistry.kindOf(type);
                if (kind != ContentKind.NONE) {
                    var fieldId = map.get("modelFieldId") instanceof String id && StringUtils.isNotEmpty(id) ? id : null;
                    var fieldKey = map.get("field") instanceof String key && StringUtils.isNotEmpty(key) ? key : null;
                    if (fieldId != null || fieldKey != null) {
                        bindings.add(new ContentBinding(kind, fieldId, fieldKey));
                    }
                }
            }
            for (var value : map.values()) {
                walk(value, bindings);
            }
        } else if (node instanceof List<?> list) {
            for (var item : list) {
                walk(item, bindings);
            }
        }
    }
}
