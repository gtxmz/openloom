package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * 文档解析出的图片
 */
@Data
public class ParsedImage {
    /**
     * 图片来源（EMBED=文档内嵌，URL=外链）
     */
    private AiImageSourceEnum source;
    /**
     * 图片内容（source=EMBED时非空）
     */
    private byte[] data;
    /**
     * 图片外链地址（source=URL时非空）
     */
    private String url;
    /**
     * 图片名称（原始文件名或链接文件名）
     */
    private String name;
    /**
     * 图片扩展名（小写，不含点）
     */
    private String ext;
}
