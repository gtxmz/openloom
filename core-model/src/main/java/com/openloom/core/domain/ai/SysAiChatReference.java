package com.openloom.core.domain.ai;

import lombok.Data;

import java.util.List;

/**
 * 聊天检索引用（随助手消息返回/落库的知识片段与配图）
 */
@Data
public class SysAiChatReference {
    /**
     * 命中的知识块id
     */
    private Long chunkId;
    /**
     * 知识块所属文档id
     */
    private Long docId;
    /**
     * 知识块所属文档名称
     */
    private String docName;
    /**
     * 知识块在文档内的序号
     */
    private Integer seq;
    /**
     * 知识块内容摘要（截取展示用）
     */
    private String snippet;
    /**
     * 相似度得分（0~1，越大越相关）
     */
    private Double score;
    /**
     * 知识块关联的图片（随命中知识展示）
     */
    private List<SysAiChatReferenceImage> images;
}
