package com.openloom.core.domain.bizDesign;

import java.util.Map;

/**
 * 内容型组件注册表：组件 type → 内容类型（视图保存/发布时反推字段标记的分派依据）
 * <p>组件类型名为前端设计器注册名（displayComponents.ts / formComponents.ts），
 * 新增内容型组件在此登记一行即自动纳入反推，无需改动扫描与服务逻辑。</p>
 * <p>仅登记「编辑/展示内容型值」的组件：html / richTextDisplay 渲染 HTML（当前展示组件以静态 props.content
 * 为主，支持字段绑定后自动纳入），markdown 渲染 Markdown，richText 为表单富文本编辑器
 * （field + modelFieldId 绑定，是现实打标的主要来源）。</p>
 */
public class ContentKindRegistry {
    private ContentKindRegistry() {
    }

    /**
     * 组件类型 → 内容类型固定映射
     */
    private static final Map<String, ContentKind> COMPONENT_KINDS = Map.of(
            "html", ContentKind.HTML,
            "richText", ContentKind.HTML,
            "richTextDisplay", ContentKind.HTML,
            "markdown", ContentKind.MARKDOWN
    );

    /**
     * 查组件类型对应的内容类型
     *
     * @param componentType 组件 type 名（schema JSON 中的 type 值，可为 null）
     * @return 内容类型；非内容型组件或 null 返回 {@link ContentKind#NONE}
     */
    public static ContentKind kindOf(String componentType) {
        if (componentType == null) {
            return ContentKind.NONE;
        }
        return COMPONENT_KINDS.getOrDefault(componentType, ContentKind.NONE);
    }
}
