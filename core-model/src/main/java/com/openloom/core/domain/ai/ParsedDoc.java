package com.openloom.core.domain.ai;

import lombok.Data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 文档解析结果（统一「段落序列 + 图片锚点」结构）
 */
@Data
public class ParsedDoc {
    /**
     * 段落序列（每个元素是一个逻辑段落或行）
     */
    private List<String> paragraphs = new ArrayList<>();
    /**
     * 图片锚点：段落下标 → 锚定在该段落末尾的图片列表
     */
    private Map<Integer, List<ParsedImage>> images = new HashMap<>();

    /**
     * 追加一个段落
     *
     * @param text 段落文本
     */
    public void addParagraph(String text) {
        paragraphs.add(text == null ? "" : text);
    }

    /**
     * 在指定段落后追加一张图片
     *
     * @param paragraphIndex 段落下标
     * @param image          图片
     */
    public void addImage(int paragraphIndex, ParsedImage image) {
        images.computeIfAbsent(Math.max(paragraphIndex, 0), key -> new ArrayList<>()).add(image);
    }
}
