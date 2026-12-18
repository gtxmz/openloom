package com.openloom.core.domain.configSync;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 配置同步包清单：记录同步来源与规模，用于正式区审计留痕（来源环境、操作者、时间、对象数量）。
 */
@Data
public class SyncManifest {
    /**
     * 来源环境名称（测试区在目标环境配置里登记的别名）
     */
    private String sourceName;
    /**
     * 来源环境访问地址（仅留痕，正式区不回调）
     */
    private String sourceUrl;
    /**
     * 发起同步的测试区操作人账号
     */
    private String operator;
    /**
     * 同步发起时间
     */
    private LocalDateTime syncTime;
    /**
     * 包内主对象总行数（不含版本行）
     */
    private int objectCount;
}
