package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.domain.bizDesign.ContentKind;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.msg.OutputChannel;
import com.openloom.common.utils.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

import java.util.Collection;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 内容型字段统一消毒工具（写入净化与出口消毒共用同一白名单）
 * <p>写入侧：BizDataService 在各物理写点的公共汇聚函数处调 {@link #sanitizeRow}/{@link #sanitizeField}，
 * 按字段标记（sys_biz_data_model_field.content_kind）对内容型字段做「保存即净化」；
 * 出口侧：HTML 渲染通道（企微 mpnews 等）过 {@link #sanitizeForChannel(OutputChannel, String)}。</p>
 * <p>口径：HTML 过 jsoup 白名单净化；MARKDOWN 保留原始语法不净化（渲染端以 html:false 输出并对结果收口）；
 * NONE/null 恒等放行。净化是幂等的：sanitize(sanitize(x)) == sanitize(x)。</p>
 * <p>图片相对路径：富文本内嵌图片 src 存环境无关的相对路径（如 /api/common/file?id=xx），净化时以占位
 * baseUri 解析通过协议白名单校验，并开启 preserveRelativeLinks 保留原相对形态输出（不落盘绝对地址）。</p>
 * <p><b>同步维护点A</b>：白名单与前端 {@code src/utils/sanitizeHtml.ts}（DOMPurify 封装）同口径，
 * 前端收紧/放宽时必须同步修改本类，否则同一内容在写入态与渲染态两套标准下行为不一致。</p>
 */
public class ContentSanitizer {
    private ContentSanitizer() {
    }

    /**
     * HTML 白名单：jsoup relaxed 基线 + 富文本编辑器常用标签/属性增强
     * <p>同步维护点A：与前端 sanitizeHtml.ts 同口径。</p>
     */
    private static final Safelist SAFELIST = buildSafelist();
    /**
     * style 属性二级收口：命中任一模式即删除整个 style 属性
     * <p>jsoup 白名单只能放行 style 键，无法校验其内容；url()/expression()/javascript: 等可用于外联探测或
     * 老引擎脚本执行，position:fixed/absolute 可覆盖页面布局做 UI 钓鱼，整属性删除取保守侧。</p>
     */
    private static final Pattern DANGEROUS_STYLE = Pattern.compile(
            "url\\s*\\(|expression\\s*\\(|javascript\\s*:|vbscript\\s*:|@import|behavior\\s*:|-moz-binding|position\\s*:\\s*(fixed|absolute)",
            Pattern.CASE_INSENSITIVE);
    /**
     * 净化的占位基地址：相对 URL（富文本内嵌图片 src）经 baseUri 解析后通过协议白名单校验，
     * 输出由 {@link Safelist#preserveRelativeLinks(boolean)} 保留原相对形态（环境无关，不落盘绝对地址）
     */
    private static final String PLACEHOLDER_BASE_URI = "http://localhost/";

    /**
     * 按内容类型净化单值
     *
     * @param kind    内容类型（null 与 {@link ContentKind#NONE} 恒等放行）
     * @param content 待净化内容（null 原样返回）
     * @return 净化后内容；HTML 过白名单，MARKDOWN/NONE 原样
     */
    public static String sanitize(ContentKind kind, String content) {
        if (content == null || kind == null || kind == ContentKind.NONE) {
            return content;
        }
        return switch (kind) {
            case HTML -> cleanHtml(content);
            case MARKDOWN -> content;
            default -> throw new BusinessException("未知的ContentKind枚举: " + kind);
        };
    }

    /**
     * 按字段标记净化行内单值（filterMainData 等逐列处理场景用）
     *
     * @param field 字段元数据（以其 contentKind 标记决定口径，可为 null）
     * @param value 待写入值（仅 String 值参与净化，其他类型原样返回）
     * @return 净化后值
     */
    public static Object sanitizeField(SysBizDataModelFieldEntity field, Object value) {
        if (field == null || !(value instanceof String text)) {
            return value;
        }
        return sanitize(ContentKind.from(field.getContentKind()), text);
    }

    /**
     * 按字段元数据净化整行数据（键为 fieldKey；仅 String 值且标记非 NONE 的列被净化，就地修改）
     *
     * @param fields 字段元数据集合（可为 null/空）
     * @param row    行数据（可为 null/空）
     */
    public static void sanitizeRow(Collection<SysBizDataModelFieldEntity> fields, Map<String, Object> row) {
        if (fields == null || fields.isEmpty() || row == null || row.isEmpty()) {
            return;
        }
        for (var field : fields) {
            var kind = ContentKind.from(field.getContentKind());
            if (kind == ContentKind.NONE) {
                continue;
            }
            if (row.get(field.getFieldKey()) instanceof String text) {
                row.put(field.getFieldKey(), sanitize(kind, text));
            }
        }
    }

    /**
     * 按输出通道净化出口内容（HTML 渲染通道过白名单，其余通道恒等放行）
     *
     * @param channel 输出通道（null 恒等放行）
     * @param content 待输出内容（null 原样返回）
     * @return 净化后内容
     */
    public static String sanitizeForChannel(OutputChannel channel, String content) {
        if (content == null || channel == null || !channel.isHtmlRendered()) {
            return content;
        }
        return cleanHtml(content);
    }

    /**
     * 富文本可见文本判空（意见必填校验用）：抽取纯文本并归一 &nbsp;，无可见字符视为空
     * （覆盖编辑器空稿 {@code <p><br></p>}、仅空白/占位符段落等绕过场景）
     *
     * @param html 富文本HTML（可为null）
     * @return true=存在可见文本
     */
    public static boolean hasText(String html) {
        if (StringUtils.isEmpty(html)) {
            return false;
        }
        var text = Jsoup.parseBodyFragment(html).text().replace('\u00a0', ' ').trim();
        return !text.isEmpty();
    }

    /**
     * HTML 白名单净化（幂等）
     * <p>先用 jsoup Cleaner 按白名单清洗，再对残留 style 属性做危险模式二次收口；
     * prettyPrint=false 保证还原原样排版而不插入缩进换行；baseUri 用占位地址以兼容相对图片路径。</p>
     *
     * @param html 原始 HTML
     * @return 净化后 HTML
     */
    private static String cleanHtml(String html) {
        var clean = new Cleaner(SAFELIST).clean(Jsoup.parseBodyFragment(html, PLACEHOLDER_BASE_URI));
        clean.outputSettings(new Document.OutputSettings().prettyPrint(false));
        for (var element : clean.select("[style]")) {
            if (DANGEROUS_STYLE.matcher(element.attr("style")).find()) {
                element.removeAttr("style");
            }
        }
        return clean.body().html();
    }

    /**
     * 构建白名单：jsoup relaxed 基线（已含基础富文本标签与 http/https/ftp/mailto 协议限制）+ 编辑器排版所需增强项
     * <p>不放行的：script/iframe/object/embed/form/svg/math 类标签、on* 事件属性、data: 与 javascript: 协议
     * （relaxed 默认协议白名单天然拒绝，图片/视频类属性统一要求 http/https）。</p>
     * <p>input 仅放行 type/disabled/checked：wangeditor 待办列表的勾选框由
     * {@code <input type="checkbox" disabled checked>} 承载，剥掉会丢失编辑器既有功能；
     * 该组合无脚本执行面（formaction 等提交类属性不放行，on* 一律移除）。</p>
     *
     * @return 白名单实例
     */
    private static Safelist buildSafelist() {
        var safelist = Safelist.relaxed()
                .addTags("s", "del", "ins", "hr", "figure", "figcaption", "video", "source", "audio", "input")
                .addAttributes(":all", "style")
                .addAttributes("input", "type", "disabled", "checked")
                .addAttributes("video", "src", "controls", "width", "height", "poster")
                .addAttributes("audio", "src", "controls")
                .addAttributes("source", "src", "type")
                .addAttributes("td", "colspan", "rowspan")
                .addAttributes("th", "colspan", "rowspan")
                .addAttributes("a", "target", "rel");
        safelist.addProtocols("video", "src", "http", "https");
        safelist.addProtocols("video", "poster", "http", "https");
        safelist.addProtocols("audio", "src", "http", "https");
        safelist.addProtocols("source", "src", "http", "https");
        //保留相对 URL 原形态：图片 src 存环境无关相对路径，不因净化被改写为绝对地址
        safelist.preserveRelativeLinks(true);
        return safelist;
    }
}
