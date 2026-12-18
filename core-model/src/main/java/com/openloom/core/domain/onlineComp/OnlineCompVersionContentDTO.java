package com.openloom.core.domain.onlineComp;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 在线组件版本内容 DTO（版本对比用，不含产物正文，只给哈希）
 *
 */
@Data
public class OnlineCompVersionContentDTO {
    /**
     * 内容来源：DRAFT=当前草稿，CURRENT=当前生效，VERSION=历史版本
     */
    private String source;
    /**
     * 版本号（草稿与从未发布的生效内容为空）
     */
    private Integer version;
    /**
     * 元数据 JSON
     */
    private String meta;
    /**
     * PC 端 SFC 源码
     */
    private String sourcePc;
    /**
     * 移动端 SFC 源码
     */
    private String sourceMobile;
    /**
     * 双端产物合并哈希
     */
    private String artifactHash;
    /**
     * 产物对应的编译器版本
     */
    private String compilerVersion;
    /**
     * 更新时间（草稿为草稿保存时间，版本为发布时间）
     */
    private LocalDateTime updateTime;
}
