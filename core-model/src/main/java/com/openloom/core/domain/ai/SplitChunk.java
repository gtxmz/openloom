package com.openloom.core.domain.ai;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 文档分块结果
 */
@Data
public class SplitChunk {
    /**
     * 分块文本内容
     */
    private String content;
    /**
     * 归属本块的图片（随命中的知识片段一起展示）
     */
    private List<ParsedImage> images = new ArrayList<>();
}
