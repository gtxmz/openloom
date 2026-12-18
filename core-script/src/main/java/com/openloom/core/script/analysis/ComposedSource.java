package com.openloom.core.script.analysis;

import java.util.Map;

/**
 * 合成后的分析源码及位置映射。
 * <p>用户代码区按行与原文一一对应（import 行在合成源码中留空行），因此行号只需固定偏移；
 * 分析模板不添加缩进，列号默认不变，仅表达式模式首行存在 {@code return } 前缀偏移。</p>
 */
public final class ComposedSource {
    /**
     * 合成后的完整源码
     */
    private final String source;
    /**
     * 用户代码第一行在合成源码中的行号（1 基）
     */
    private final int userStartLine;
    /**
     * 首行在用户内容前插入的字符数（表达式模式为 7，其余为 0）
     */
    private final int firstLinePrefixLength;
    /**
     * 用户 import 行映射：合成源码头部行号（1 基）→ 用户原文行号（1 基）
     */
    private final Map<Integer, Integer> headLineToUserLine;
    /**
     * 合成源码每行起始 offset：下标为行号减一
     */
    private final int[] lineStartOffsets;

    /**
     * @param source                合成后的完整源码
     * @param userStartLine         用户代码第一行在合成源码中的行号
     * @param firstLinePrefixLength 首行前缀长度
     * @param headLineToUserLine    头部行到用户行的映射
     */
    public ComposedSource(String source, int userStartLine, int firstLinePrefixLength,
                          Map<Integer, Integer> headLineToUserLine) {
        this.source = source;
        this.userStartLine = userStartLine;
        this.firstLinePrefixLength = firstLinePrefixLength;
        this.headLineToUserLine = headLineToUserLine;
        this.lineStartOffsets = buildLineStartOffsets(source);
    }

    /**
     * 构建每行起始 offset
     *
     * @param text 源码
     * @return 行起始 offset 数组
     */
    private static int[] buildLineStartOffsets(String text) {
        int lineCount = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lineCount++;
            }
        }
        int[] offsets = new int[lineCount];
        offsets[0] = 0;
        int line = 1;
        for (int i = 0; i < text.length() && line < lineCount; i++) {
            if (text.charAt(i) == '\n') {
                offsets[line++] = i + 1;
            }
        }
        return offsets;
    }

    /**
     * 用户行号转合成源码行号
     *
     * @param userLine 用户行号（1 基）
     * @return 合成源码行号（1 基）
     */
    public int toWrappedLine(int userLine) {
        return userLine + userStartLine - 1;
    }

    /**
     * 用户列号转合成源码列号
     *
     * @param userLine 用户行号（1 基）
     * @param column   用户列号（1 基）
     * @return 合成源码列号（1 基）
     */
    public int toWrappedColumn(int userLine, int column) {
        return userLine == 1 ? column + firstLinePrefixLength : column;
    }

    /**
     * 用户行列转合成源码 offset
     *
     * @param userLine 用户行号（1 基）
     * @param column   用户列号（1 基）
     * @return 合成源码 offset（0 基）
     */
    public int toWrappedOffset(int userLine, int column) {
        int wrappedLine = toWrappedLine(userLine);
        if (wrappedLine < 1) {
            return 0;
        }
        int start = wrappedLine - 1 < lineStartOffsets.length
                ? lineStartOffsets[wrappedLine - 1]
                : source.length();
        int offset = start + Math.max(0, toWrappedColumn(userLine, column) - 1);
        return Math.min(offset, source.length());
    }

    /**
     * 合成源码行号转用户行号
     *
     * @param wrappedLine 合成源码行号（1 基）
     * @return 用户行号（1 基）；头部非用户行返回 -1
     */
    public int toUserLine(int wrappedLine) {
        Integer headLine = headLineToUserLine.get(wrappedLine);
        if (headLine != null) {
            return headLine;
        }
        if (wrappedLine >= userStartLine) {
            return wrappedLine - userStartLine + 1;
        }
        return -1;
    }

    /**
     * 合成源码列号转用户列号
     * <p>javac 诊断列号按制表位（tab 展开为 8 列）计算，Monaco 按字符计数，
     * 因此需把展开列换算回用户原文的字符列。</p>
     *
     * @param wrappedLine   合成源码行号（1 基）
     * @param wrappedColumn 合成源码列号（1 基）
     * @return 用户列号（1 基）
     */
    public int toUserColumn(int wrappedLine, int wrappedColumn) {
        if (headLineToUserLine.containsKey(wrappedLine)) {
            return 1;
        }
        int displayColumn = wrappedColumn;
        int skip = 0;
        if (wrappedLine == userStartLine && firstLinePrefixLength > 0) {
            displayColumn -= firstLinePrefixLength;
            skip = firstLinePrefixLength;
        }
        if (displayColumn < 1) {
            return 1;
        }
        int start = lineStartOffset(wrappedLine) + skip;
        int end = Math.min(source.length(), lineStartOffset(wrappedLine + 1) - 1);
        int display = 1;
        int index = start;
        while (index < end && display < displayColumn) {
            char ch = source.charAt(index);
            display += ch == '\t' ? 8 - (display - 1) % 8 : 1;
            index++;
        }
        return index - start + 1;
    }

    /**
     * 取指定合成行的起始 offset
     *
     * @param line 行号（1 基）
     * @return 起始 offset
     */
    private int lineStartOffset(int line) {
        return line - 1 < lineStartOffsets.length ? lineStartOffsets[line - 1] : source.length();
    }

    /**
     * 判断合成源码行是否位于用户代码区
     *
     * @param wrappedLine 合成源码行号（1 基）
     * @return 是否位于用户区
     */
    public boolean isUserArea(int wrappedLine) {
        return wrappedLine >= userStartLine;
    }

    /**
     * 获取合成源码
     *
     * @return 合成源码
     */
    public String getSource() {
        return source;
    }

    /**
     * 获取用户代码第一行在合成源码中的行号
     *
     * @return 行号（1 基）
     */
    public int getUserStartLine() {
        return userStartLine;
    }
}
