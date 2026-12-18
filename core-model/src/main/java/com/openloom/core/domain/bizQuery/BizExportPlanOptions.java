package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.util.List;

/**
 * 运行态导出方案选项集：业务列表导出设置弹窗一次取到候选方案与平台导出行数上限。
 * <p>上限与方案一起下发，避免业务页另调设计端接口（普通业务用户无查询方案管理权限）。</p>
 */
@Data
public class BizExportPlanOptions {
    /**
     * 平台导出行数硬上限（系统配置缺失时为平台默认值）
     */
    private Integer maxRows;
    /**
     * 命中请求的导出方案摘要（保持请求中的方案顺序，失效方案不返回）
     */
    private List<BizExportPlanOption> plans;
}
