package com.openloom.core.service.bizQuery;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.bizData.BizDataAggregateQuery;
import com.openloom.core.domain.bizData.BizDataExportPlanQuery;
import com.openloom.core.domain.bizData.BizDataExportQuery;
import com.openloom.core.domain.bizData.BizDataLookupQuery;
import com.openloom.core.domain.bizData.BizDataPageQuery;
import com.openloom.core.domain.bizQuery.BizAggregateResult;
import com.openloom.core.domain.bizQuery.BizExportFile;
import com.openloom.core.domain.bizQuery.BizExportPlanOptions;
import com.openloom.core.query.BizLookupResult;

import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import com.openloom.core.service.bizData.IBizDataService;

/**
 * 统一业务读服务：按查询方案解析取数方式（模型直查/脚本/钩子），并对结果执行统一后处理管线。
 * <p>planId 为空时固定走模型直查（委托 {@link IBizDataService#page}），保持存量行为逐字段不变；
 * 方案指向脚本或钩子时按方案取数，取数结果统一走后处理管线。</p>
 */
public interface IBizQueryService {
    /**
     * 业务数据分页
     *
     * @param query 分页与筛选条件（planId 为空时固定走模型直查）
     * @return 分页结果
     */
    EasyPageResult<Map<String, Object>> page(BizDataPageQuery query);

    /**
     * 按唯一标识批量取数（引用回填、单据号展示、待办标题等场景）
     *
     * @param modelId 数据模型ID
     * @param planId  按标识批量取数方案ID（为空时走模型直查）
     * @param ids     唯一标识集合（自动去重，超过平台硬上限时拒绝）
     * @return 数据ID → 数据行（未查到的标识不出现在结果中）
     */
    Map<Long, Map<String, Object>> byIds(Long modelId, Long planId, List<Long> ids);

    /**
     * 选择器取数：按方案声明的加载方式分流（关键字分页/一次全量/逐级取数）
     * <p>关键字分页时段空关键字直接返回空集合，逐级加载按父级取值取一层，
     * 全量与逐级不依赖关键字。响应附带方案形状元数据供渲染组件决定交互。</p>
     *
     * @param query 选择器查询条件（方案ID/关键字/父级取值/页码/每页行数）
     * @return 选项结果（含 optionFormat/loadMode/keywordEnabled）
     */
    BizLookupResult lookup(BizDataLookupQuery query);

    /**
     * 查询方案归属的数据模型ID（调用方据此校验业务权限）
     *
     * @param planId 查询方案ID
     * @return 数据模型ID
     */
    Long planModelId(Long planId);

    /**
     * 列表筛选下拉的库内去重值（模型列表由查询脚本提供时拒绝，避免与列表口径不一致）
     *
     * @param modelId 数据模型ID
     * @param field   字段列名
     * @return 去重值列表
     */
    List<String> searchOptions(Long modelId, String field);

    /**
     * 聚合统计（R6）：只读指标查询，不得作为表单默认值或提交数据的来源。
     * <p>方案为空或模型方式时按库内计数（values.count）；脚本方式执行聚合脚本并返回其标量指标；
     * 聚合场景不支持钩子方式。</p>
     *
     * @param query 聚合请求（模型ID/方案ID/筛选条件/查询参数）
     * @return 聚合结果（指标、总数语义、耗时与脚本版本）
     */
    BizAggregateResult aggregate(BizDataAggregateQuery query);

    /**
     * 业务数据导出到文件（R7）：按导出方案取数并分批写入 xlsx，成功后移交文件服务托管。
     * <p>导出不分页：模型直查走游标流式读取（单条 SELECT、固定快照），钩子方式每批执行查询后钩子，
     * 脚本方式由脚本一次返回最终数据行；累计行数超过上限（平台配置、方案上限、请求上限取小）立即失败且不截断。</p>
     * <p>全局互斥由导出任务服务在创建任务时持锁 + 运行标记保证，本方法自身不持锁，
     * 以便在异步线程中执行；进度按批回调，供任务记录刷新已处理行数。</p>
     *
     * @param query    导出请求（模型/导出方案/列清单/筛选/排序/参数）
     * @param progress 已处理行数回调（每批一次；null 表示不汇报）
     * @return 导出文件句柄（fileId 由文件服务托管，临时文件已清理）
     */
    BizExportFile exportToFile(BizDataExportQuery query, IntConsumer progress);

    /**
     * 平台导出行数硬上限（系统配置 {@code open-loom.biz.export.max-rows}，缺失或非正数时取平台默认值）
     *
     * @return 导出上限
     */
    int exportLimit();

    /**
     * 运行态导出方案选项集：业务列表导出设置弹窗的候选方案与平台上限。
     * <p>与 {@link #exportLimit()} 的差别是面向业务用户（业务数据查询权限），只回请求清单内的导出场景方案，
     * 不暴露方案的筛选、参数与能力声明等管理端配置。</p>
     *
     * @param query 模型与导出方案ID清单
     * @return 平台上限与命中方案摘要
     */
    BizExportPlanOptions exportPlanOptions(BizDataExportPlanQuery query);
}
