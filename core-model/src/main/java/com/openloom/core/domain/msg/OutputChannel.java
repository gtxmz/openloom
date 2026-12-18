package com.openloom.core.domain.msg;

/**
 * 内容输出通道（出口侧消毒分派依据）。
 * <p>每项标注该通道是否会以 HTML 形式渲染内容；渲染 HTML 的通道在出口前必须经过
 * {@code ContentSanitizer#sanitizeForChannel(OutputChannel, String)} 白名单净化，
 * 其余通道按纯文本呈现恒等放行。</p>
 */
public enum OutputChannel {
    /**
     * 企微图文消息（mpnews）：正文以 HTML 渲染
     */
    MP_NEWS(true),
    /**
     * 文本消息：纯文本呈现，不渲染 HTML
     */
    TEXT(false),
    /**
     * 文本卡片消息：纯文本呈现，不渲染 HTML
     */
    TEXT_CARD(false),
    /**
     * 图文消息（news）：标题与描述按纯文本透出，不渲染 HTML
     */
    NEWS(false),
    /**
     * Markdown 消息：原生 markdown 语法呈现，不渲染 HTML
     */
    MARKDOWN(false),
    /**
     * 媒体消息（图片/语音/视频/文件）：不渲染 HTML
     */
    MEDIA(false),
    /**
     * Excel 导出：单元格为文本呈现，HTML 不执行（转义反而破坏保真），恒等放行
     */
    EXCEL(false);

    /**
     * 该通道是否以 HTML 形式渲染内容
     */
    private final boolean htmlRendered;

    OutputChannel(boolean htmlRendered) {
        this.htmlRendered = htmlRendered;
    }

    /**
     * 是否以 HTML 形式渲染内容
     *
     * @return true=内容按 HTML 渲染，出口需白名单净化
     */
    public boolean isHtmlRendered() {
        return htmlRendered;
    }
}
