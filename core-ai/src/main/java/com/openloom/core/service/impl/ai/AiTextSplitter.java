package com.openloom.core.service.impl.ai;

import com.openloom.core.domain.ai.ParsedDoc;
import com.openloom.core.domain.ai.ParsedImage;
import com.openloom.core.domain.ai.SplitChunk;
import com.openloom.core.utils.AiImageMarkUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 知识库文档分块工具
 * 段落优先：按整段落累积到目标大小；超长单段按固定步长滑窗切分；块间保留尾部重叠字符；图片按锚点归入段末所在块
 * <p>文本中的图片以标记形式内嵌：段落末尾锚定的图片（含空段延迟图）在段末按块内序追加
 * {@code [img:k]}，序号与块的图片列表顺序一致；重叠区不携带任何标记（避免新块出现指向错误图片的悬空标记）。</p>
 */
public class AiTextSplitter {
    /**
     * 段落之间的连接符
     */
    private static final char PARAGRAPH_SEPARATOR = '\n';

    private AiTextSplitter() {
    }

    /**
     * 将文档解析结果切分为知识块
     *
     * @param doc          文档解析结果（段落序列 + 图片锚点）
     * @param chunkSize    分块大小（字符数，至少1）
     * @param chunkOverlap 分块重叠字符数（自动收窄到小于chunkSize）
     * @return 分块列表（文档无有效文本时为空列表）
     */
    public static List<SplitChunk> split(ParsedDoc doc, int chunkSize, int chunkOverlap) {
        int size = Math.max(chunkSize, 1);
        int overlap = Math.max(0, Math.min(chunkOverlap, size - 1));
        int step = size - overlap;
        List<SplitChunk> chunks = new ArrayList<>();
        var buf = new StringBuilder();
        var bufImages = new ArrayList<ParsedImage>();
        // 空段落上锚定的图片：延迟到下一个有效段落的归属块
        var carryImages = new ArrayList<ParsedImage>();
        List<String> paragraphs = doc.getParagraphs();
        for (int i = 0; i < paragraphs.size(); i++) {
            String raw = paragraphs.get(i);
            String paragraph = raw == null ? "" : raw.strip();
            List<ParsedImage> anchored = doc.getImages().get(i);
            if (paragraph.isEmpty()) {
                if (anchored != null) {
                    carryImages.addAll(anchored);
                }
                continue;
            }
            if (paragraph.length() > size) {
                // 超长单段：先输出当前缓冲，再对该段滑窗切分，图片归含段尾的子块
                flush(chunks, buf, bufImages);
                if (anchored != null) {
                    carryImages.addAll(anchored);
                }
                splitLongParagraph(chunks, paragraph, carryImages, size, step);
                carryImages.clear();
            } else {
                if (buf.length() > 0 && buf.length() + 1 + paragraph.length() > size) {
                    // 加入该段将超出目标大小：先保留尾部的重叠字符，再输出当前块
                    String tail = tail(buf, overlap);
                    flush(chunks, buf, bufImages);
                    buf.append(tail);
                }
                if (buf.length() > 0) {
                    buf.append(PARAGRAPH_SEPARATOR);
                }
                buf.append(paragraph);
                int markFrom = bufImages.size() + 1;
                bufImages.addAll(carryImages);
                carryImages.clear();
                if (anchored != null) {
                    bufImages.addAll(anchored);
                }
                appendMarks(buf, markFrom, bufImages.size());
            }
        }
        flush(chunks, buf, bufImages);
        if (!carryImages.isEmpty() && !chunks.isEmpty()) {
            // 文档末尾空段落的图片：附到最后一个块，并在块末追加对应标记
            var lastChunk = chunks.get(chunks.size() - 1);
            int markFrom = lastChunk.getImages().size() + 1;
            lastChunk.getImages().addAll(carryImages);
            var content = new StringBuilder(lastChunk.getContent());
            for (int k = markFrom; k <= lastChunk.getImages().size(); k++) {
                content.append(AiImageMarkUtils.mark(k));
            }
            lastChunk.setContent(content.toString());
        }
        return chunks;
    }

    /**
     * 输出当前缓冲为一个知识块
     *
     * @param chunks 已输出的知识块列表（追加写）
     * @param buf    当前文本缓冲（输出后清空）
     * @param images 缓冲内累积的图片（输出后清空）
     */
    private static void flush(List<SplitChunk> chunks, StringBuilder buf, List<ParsedImage> images) {
        if (buf.isEmpty()) {
            return;
        }
        var chunk = new SplitChunk();
        chunk.setContent(buf.toString().strip());
        chunk.getImages().addAll(images);
        chunks.add(chunk);
        buf.setLength(0);
        images.clear();
    }

    /**
     * 超长单段按固定步长滑窗切分
     *
     * @param chunks    已输出的知识块列表（追加写）
     * @param paragraph 超长段落文本
     * @param images    该段落关联的图片（归入含段尾的子块，并在其块末追加对应标记）
     * @param size      分块大小（字符数）
     * @param step      滑窗步长（大于0）
     */
    private static void splitLongParagraph(List<SplitChunk> chunks, String paragraph, List<ParsedImage> images, int size, int step) {
        int start = 0;
        while (start < paragraph.length()) {
            int end = Math.min(start + size, paragraph.length());
            boolean last = end == paragraph.length();
            var chunk = new SplitChunk();
            if (last) {
                chunk.getImages().addAll(images);
                var content = new StringBuilder(paragraph.substring(start, end));
                for (int k = 1; k <= images.size(); k++) {
                    content.append(AiImageMarkUtils.mark(k));
                }
                chunk.setContent(content.toString());
            } else {
                chunk.setContent(paragraph.substring(start, end));
            }
            chunks.add(chunk);
            if (last) {
                break;
            }
            start += step;
        }
    }

    /**
     * 取缓冲尾部的重叠字符（先剥离图片标记再取尾部：标记对文本重叠无意义，
     * 完整标记进入新块会指向错误图片、残缺碎片会成为脏文本）
     *
     * @param buf     文本缓冲
     * @param overlap 重叠字符数
     * @return 尾部重叠字符串（重叠为0或缓冲为空时返回空串）
     */
    private static String tail(StringBuilder buf, int overlap) {
        if (overlap <= 0 || buf.isEmpty()) {
            return "";
        }
        String plain = AiImageMarkUtils.strip(buf.toString());
        return plain.substring(Math.max(0, plain.length() - overlap));
    }

    /**
     * 在缓冲末尾追加图片标记（序号为闭区间[from, to]）
     *
     * @param buf  文本缓冲
     * @param from 起始序号
     * @param to   结束序号（小于from时不追加）
     */
    private static void appendMarks(StringBuilder buf, int from, int to) {
        for (int k = from; k <= to; k++) {
            buf.append(AiImageMarkUtils.mark(k));
        }
    }
}
