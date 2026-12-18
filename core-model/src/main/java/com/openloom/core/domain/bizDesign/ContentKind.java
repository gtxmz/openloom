package com.openloom.core.domain.bizDesign;

/**
 * 业务数据模型字段的内容类型标记（对应 sys_biz_data_model_field.content_kind）。
 * <p>视图保存/发布时由 {@link ContentSignalScanner} 扫描组件字段绑定自动反推，设计者无需感知；
 * 标记单调置位：一旦置为 HTML/MARKDOWN 不再取消。写入端按标记决定净化口径
 * （{@code ContentSanitizer#sanitize(ContentKind, String)}），
 * 未标记（null）与 NONE 同口径恒等放行。</p>
 */
public enum ContentKind {
    /**
     * 非内容型：不做任何处理
     */
    NONE,
    /**
     * HTML 内容：写入时按白名单净化（富文本编辑器、Html/富文本展示组件绑定的字段）
     */
    HTML,
    /**
     * Markdown 内容：保留原始 md 语法不净化（渲染端以 html:false 输出并对结果收口）
     */
    MARKDOWN;

    /**
     * 库中标记值转枚举，null 与未知值一律按 {@link #NONE} 处理
     * <p>未知值不报错：标记列由平台自身写入，出现未知值说明数据被外部改动，按「不净化」放行会开 XSS 口子，
     * 但按 HTML 净化可能误伤；与读取侧（BizDataService）的容错口径保持一致——新标记值必须先升级本枚举再落库</p>
     *
     * @param value 库中存储的标记字符串（可为 null）
     * @return 对应枚举；null/未知值返回 {@link #NONE}
     */
    public static ContentKind from(String value) {
        if (value == null) {
            return NONE;
        }
        return switch (value) {
            case "HTML" -> HTML;
            case "MARKDOWN" -> MARKDOWN;
            default -> NONE;
        };
    }
}
