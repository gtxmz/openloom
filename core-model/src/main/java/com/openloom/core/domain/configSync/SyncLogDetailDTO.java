package com.openloom.core.domain.configSync;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 配置同步记录详情：列表行字段 + 明细与提示项 JSON（前端按动作类型分支渲染）。
 */
@Data
public class SyncLogDetailDTO {
    /**
     * 记录主键
     */
    private Long id;
    /**
     * 动作类型枚举名
     */
    private String action;
    /**
     * 动作中文名
     */
    private String actionLabel;
    /**
     * 发起人（接收端为包内记录的测试区发起人）
     */
    private String operatorName;
    /**
     * 本环境执行时的认证账号
     */
    private String targetAccount;
    /**
     * 来源环境
     */
    private String sourceName;
    /**
     * 目标环境
     */
    private String targetName;
    /**
     * 目标环境地址
     */
    private String targetUrl;
    /**
     * 同步包生成时间
     */
    private LocalDateTime syncTime;
    /**
     * 执行开始时间
     */
    private LocalDateTime startTime;
    /**
     * 执行结束时间
     */
    private LocalDateTime endTime;
    /**
     * 耗时（毫秒）
     */
    private Long costMs;
    /**
     * 是否成功
     */
    private Boolean success;
    /**
     * 结果摘要或失败原因
     */
    private String message;
    /**
     * 对象行数
     */
    private Integer objectCount;
    /**
     * 新增行数
     */
    private Integer createdCount;
    /**
     * 更新行数
     */
    private Integer updatedCount;
    /**
     * 删除行数
     */
    private Integer deletedCount;
    /**
     * 失败行数
     */
    private Integer failedCount;
    /**
     * 明细 JSON（结构随动作变化）
     */
    private String detail;
    /**
     * 提示项 JSON
     */
    private String warnings;
    /**
     * 记录时间
     */
    private LocalDateTime createTime;
}
