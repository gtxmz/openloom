package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 运行态导出方案摘要（业务列表导出设置弹窗的候选与默认值来源）。
 * <p>只承载导出所需的字段，不暴露方案的筛选、参数、能力声明等其它配置；
 * 与设计端 {@link BizQueryPlanDTO} 分列，避免业务页经由管理端接口读取方案配置。</p>
 */
@Data
public class BizExportPlanOption {
    /**
     * 方案ID
     */
    private Long id;
    /**
     * 方案名称（同模型同场景唯一）
     */
    private String name;
    /**
     * 取数方式（MODEL=模型直查 / HOOK=钩子加工 / SCRIPT=查询脚本）
     */
    private String mode;
    /**
     * 是否启用（停用方案保留在清单中并由前端标注，运行期导出会被拒绝）
     */
    private Boolean enabled;
    /**
     * 默认导出列（为空表示导出全部可导出字段）
     */
    private List<String> exportColumns;
    /**
     * 导出列展示类型（字段键 → IMAGE/FILE，空或 TEXT 表示普通文本；导出弹窗只读展示）
     */
    private Map<String, BizExportCellType> exportCellTypes;
    /**
     * 方案导出行数上限（为空表示只受平台上限约束）
     */
    private Integer exportMaxRows;
}
