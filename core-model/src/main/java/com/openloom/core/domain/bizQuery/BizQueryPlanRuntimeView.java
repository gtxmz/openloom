package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.util.List;

/**
 * 运行态列表方案视图（业务列表组件运行时读取）。
 * <p>只承载运行态渲染所需的能力声明与查询参数定义，不暴露取数方式、脚本/钩子绑定、导出列等设计端配置；
 * 与设计端 {@link BizQueryPlanDTO} 分列，业务页不经由方案管理接口读取方案配置。</p>
 */
@Data
public class BizQueryPlanRuntimeView {
    /**
     * 方案ID
     */
    private Long id;
    /**
     * 能力声明（null 或空表示不限制入口）
     */
    private List<String> capabilities;
    /**
     * 查询参数定义（列表参数查询区的渲染来源）
     */
    private List<BizQueryParamDef> params;
}
