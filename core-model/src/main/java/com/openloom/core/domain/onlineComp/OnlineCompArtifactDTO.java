package com.openloom.core.domain.onlineComp;

import lombok.Data;

/**
 * 在线组件编译产物（供页面运行时加载）
 *
 */
@Data
public class OnlineCompArtifactDTO {
    /**
     * 组件编码
     */
    private String code;
    /**
     * 平台（pc/mobile）
     */
    private String platform;
    /**
     * 产物版本号
     */
    private Integer version;
    /**
     * 编译产物 JSON
     */
    private String artifact;
    /**
     * 产物哈希
     */
    private String artifactHash;
    /**
     * 编译器版本
     */
    private String compilerVersion;
}
