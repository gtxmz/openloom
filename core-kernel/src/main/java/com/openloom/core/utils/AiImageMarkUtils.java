package com.openloom.core.utils;

import java.util.regex.Pattern;

/**
 * AI回答内嵌图片的标记工具
 * <p>标记形如 {@code [img:1]}，序号为配图在「映射列表」中的位置：编码期为块内序（第1张为1），
 * 拼系统提示词时重编号为全部引用配图的平铺序，前端按该消息的引用配图平铺列表还原为图片。
 * 边界口径：完整标记越界（序号超出配图总数）或序号解析失败时删除；数字中断的半截标记与
 * 末尾未成形的标记前缀一律删除（流式输出的中间态不显示残缺标记）。</p>
 */
public class AiImageMarkUtils {
    /**
     * 标记前缀（形如 [img:）
     */
    private static final String PREFIX = "[img:";
    /**
     * 完整标记的匹配模式（捕获序号数字）
     */
    private static final Pattern MARK_PATTERN = Pattern.compile("\\[img:(\\d+)]");
    /**
     * 数字中断的半截标记模式（序号数字后既不是数字也不是右方括号）
     */
    private static final Pattern BROKEN_MARK_PATTERN = Pattern.compile("\\[img:\\d+(?![\\d\\]])");
    /**
     * 末尾未成形的标记前缀模式（无序号数字，仅前缀形态到达文本末尾）
     */
    private static final Pattern TAIL_PREFIX_PATTERN = Pattern.compile("\\[i?m?g?:?$");

    private AiImageMarkUtils() {
    }

    /**
     * 生成图片标记
     *
     * @param index 标记序号（从1开始）
     * @return 形如 [img:index] 的标记文本
     */
    public static String mark(int index) {
        return PREFIX + index + "]";
    }

    /**
     * 重编号文本中的图片标记：局部序号 → 全局序号
     * <p>局部序号超出 [1, imageCount] 范围的标记（越界序号、幻觉序号）直接删除；
     * 半截标记（数字中断、末尾未成形前缀）一并删除。</p>
     *
     * @param text       待处理文本
     * @param offset     全局序号偏移（前序引用的配图总数）
     * @param imageCount 该文本对应的配图总数（局部序号的有效上限）
     * @return 重编号后的文本（text为null时返回空串）
     */
    public static String reindex(String text, int offset, int imageCount) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        var matcher = MARK_PATTERN.matcher(text);
        var builder = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            builder.append(text, last, matcher.start());
            int local = parseIndex(matcher.group(1));
            if (local >= 1 && local <= imageCount) {
                builder.append(mark(offset + local));
            }
            last = matcher.end();
        }
        builder.append(text, last, text.length());
        return clean(builder.toString());
    }

    /**
     * 剥离文本中的图片标记（含半截标记，供片段展示使用）
     *
     * @param text 待处理文本
     * @return 剥离后的文本（text为null时返回空串）
     */
    public static String strip(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return clean(MARK_PATTERN.matcher(text).replaceAll(""));
    }

    /**
     * 取文本前maxLength个字符作为截断头；截断点若落在图片标记内部，回退到该标记起点
     * <p>用于片段摘要截断，避免产生无效半截标记传给模型或前端。</p>
     *
     * @param text      待截断文本
     * @param maxLength 最大字符数
     * @return 截断头文本
     */
    public static String cutBeforeBrokenMark(String text, int maxLength) {
        String head = text.substring(0, Math.min(maxLength, text.length()));
        int start = head.lastIndexOf(PREFIX);
        while (start >= 0) {
            int digitEnd = start + PREFIX.length();
            while (digitEnd < head.length() && Character.isDigit(head.charAt(digitEnd))) {
                digitEnd++;
            }
            boolean closed = digitEnd > start + PREFIX.length() && digitEnd < head.length() && head.charAt(digitEnd) == ']';
            if (closed) {
                return head;
            }
            head = head.substring(0, start);
            start = head.lastIndexOf(PREFIX);
        }
        return head;
    }

    /**
     * 删除半截标记与末尾未成形的标记前缀
     *
     * @param text 待清理文本
     * @return 清理后的文本
     */
    private static String clean(String text) {
        return TAIL_PREFIX_PATTERN.matcher(BROKEN_MARK_PATTERN.matcher(text).replaceAll("")).replaceAll("");
    }

    /**
     * 解析标记序号数字（超出int范围视为无效）
     *
     * @param digits 序号数字串
     * @return 序号（无效时返回-1）
     */
    private static int parseIndex(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
