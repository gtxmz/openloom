package com.openloom.core.domain.onlineComp;

import lombok.Data;

/**
 * 在线组件引用项
 *
 */
@Data
public class OnlineCompRefDTO {
    /**
     * 引用方类型：DYPAGE=动态页面，BIZVIEW=业务视图
     */
    private String refType;
    /**
     * 引用位置：CURRENT=当前生效内容，DRAFT=未发布草稿，VERSION=历史版本
     */
    private String location;
    /**
     * 引用方ID
     */
    private Long refId;
    /**
     * 引用方名称
     */
    private String refName;
    /**
     * 引用方编码（动态页面为页面路径/编码，业务视图为视图编码）
     */
    private String refCode;
    /**
     * 历史版本号（location=VERSION 时有值）
     */
    private Integer version;
    /**
     * 命中次数
     */
    private Integer hitCount;
    /**
     * 命中路径（组件链路，深度截断）
     */
    private String hitPath;
}
