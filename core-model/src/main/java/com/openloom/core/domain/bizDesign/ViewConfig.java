package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.List;

/**
 * 数据库视图模型的配置态定义（保存在模型元数据 sys_biz_data_model.view_config 中，LONG_TEXT JSON）。
 * <p>非空 = 由 UI 配置生成维护（viewSql 由保存时按本对象生成写入）；为空 = 手写 SQL 维护。
 * 模式由本对象是否为空推导，不另设 mode 列，避免标记与内容漂移。</p>
 */
@Data
public class ViewConfig {
    /**
     * 输出列清单（视图的列集合，顺序即 SELECT 输出顺序）
     */
    private List<ViewColumn> columns;
    /**
     * 数据分支清单（每分支一张源表，分支间 UNION ALL）
     */
    private List<ViewBranch> branches;
}
