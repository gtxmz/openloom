package com.openloom.core.service.bizQuery;

import com.openloom.core.domain.bizQuery.BizQueryMonitorQuery;
import com.openloom.core.domain.bizQuery.BizQueryMonitorSummaryDTO;

import java.util.List;
import java.util.Map;

/**
 * 查询运行日志与监控统计：调用计数落聚合表、明细日志用于排障，供监控页使用。
 * <p>监控汇总只读聚合计数表（模型直查成功也计数）；明细日志仅记失败/慢查询/脚本与钩子调用。
 * 计数与日志写入自身失败都不得影响业务主流程（实现内吞掉并告警）。</p>
 */
public interface IBizQueryRunLogService {
    /**
     * 慢查询阈值默认值（毫秒，配置项缺省时生效）
     */
    long DEFAULT_SLOW_MS = 3000L;

    /**
     * 慢查询阈值（毫秒，配置键 {@code open-loom.biz.query.slow-ms}，缺省 3000）
     * <p>配置值经 IConfigService 读取：优先 sys_config 表（缓存），无库值时回落 app.yml</p>
     *
     * @return 阈值（未配置、非法或小于 1 时按默认值处理）
     */
    long slowThresholdMs();

    /**
     * 累加一次调用计数（成功/失败都记，进程内聚合、定时刷盘）
     * <p>与明细日志解耦：模型直查成功也计数，保证监控「调用量」等于实际调用次数。</p>
     *
     * @param modelId       数据模型ID
     * @param scene         读场景：LIST/BY_IDS/LOOKUP/AGGREGATE/EXPORT
     * @param scriptId      脚本ID（模型直查/钩子方式可为 null）
     * @param scriptVersion 脚本生效版本号（未知为 null）
     * @param costMs        耗时（毫秒）
     * @param success       是否成功
     * @param error         错误摘要（成功时为 null，用于判定超时/触顶）
     */
    void count(Long modelId, String scene, Long scriptId, Integer scriptVersion, long costMs,
               boolean success, String error);

    /**
     * 记录一条查询运行日志（写失败仅告警，不影响业务）
     *
     * @param modelId       数据模型ID
     * @param scene         读场景：LIST/BY_IDS/LOOKUP/AGGREGATE
     * @param planId        查询方案ID（模型直查可为 null）
     * @param scriptId      脚本ID（模型方式或钩子方式可为 null）
     * @param scriptVersion 脚本生效版本号（未知为 null）
     * @param costMs        耗时（毫秒）
     * @param rowCount      返回行数
     * @param totalMode     总数语义：EXACT/ESTIMATED/UNKNOWN（失败时为 null）
     * @param success       是否成功
     * @param error         错误摘要（成功时为 null，实现内截断到 1000 字）
     */
    void record(Long modelId, String scene, Long planId, Long scriptId, Integer scriptVersion, long costMs,
                int rowCount, String totalMode, boolean success, String error);

    /**
     * 监控统计：按（模型/场景/脚本/版本）聚合窗口内聚合计数
     *
     * @param query 统计条件（窗口为空默认最近 24 小时，跨度上限 31 天）
     * @return 聚合统计行（调用量/失败/超时/慢查询/内存分页触顶/耗时分位）与数据覆盖范围
     */
    BizQueryMonitorSummaryDTO summary(BizQueryMonitorQuery query);

    /**
     * 清理已过期的监控聚合计数（保留期由实现按配置判定）
     */
    void cleanExpiredMetrics();

    /**
     * 监控筛选用的模型下拉（取自运行日志去重 + 模型元数据补名称）
     *
     * @return 模型清单（modelId/modelCode/modelName），按模型ID升序
     */
    List<Map<String, Object>> modelOptions();
}
