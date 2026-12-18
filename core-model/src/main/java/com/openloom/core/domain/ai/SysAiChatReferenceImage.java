package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * 聊天检索引用的配图（知识块关联图片）
 */
@Data
public class SysAiChatReferenceImage {
    /**
     * 图片文件id（source=EMBED时经对话图片接口读取）
     */
    private Long imageId;
    /**
     * 图片名称
     */
    private String name;
    /**
     * 图片扩展名（如png/jpg，不含点）
     */
    private String ext;
    /**
     * 图片来源（EMBED=内嵌已托管，URL=外链）
     */
    private AiImageSourceEnum source;
    /**
     * 外链地址（source=URL时）
     */
    private String url;
}
