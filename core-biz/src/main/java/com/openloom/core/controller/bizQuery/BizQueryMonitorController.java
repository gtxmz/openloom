package com.openloom.core.controller.bizQuery;

import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.bizQuery.BizQueryMonitorQuery;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizQuery.IBizQueryRunLogService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

/**
 * 查询与计算监控：按运行日志聚合调用量、失败/超时/慢查询/内存分页触顶与耗时分位。
 * <p>统计只读运行日志，不访问业务数据；窗口为空默认最近 24 小时，跨度上限 31 天。</p>
 */
@Controller
@Mapping("/bizQueryMonitor")
@Post
@Valid
public class BizQueryMonitorController {
    @Inject
    private IBizQueryRunLogService bizQueryRunLogService;

    @Inject
    private IBizCalcService bizCalcService;

    /**
     * 监控统计（按模型/场景/脚本/版本聚合；返回 items 明细行与数据覆盖范围）
     */
    @Mapping("/summary")
    @SuperAdmin
    public ApiResult summary(@Validated BizQueryMonitorQuery query) {
        return ApiResult.ok(bizQueryRunLogService.summary(query));
    }

    /**
     * 监控筛选用的模型下拉（取自运行日志去重，补模型编码与名称）
     */
    @Mapping("/modelOptions")
    @SuperAdmin
    public ApiResult modelOptions() {
        return ApiResult.ok(bizQueryRunLogService.modelOptions());
    }

    /**
     * 计算监控统计：按（模型/字段/阶段）聚合留痕的调用量、失败次数与耗时
     * <p>只读计算留痕，用于观察失败率与外部取值耗时；窗口为空默认最近 24 小时，跨度上限 31 天。</p>
     *
     * @param query 监控统计条件（模型与时间窗）
     * @return 聚合明细行
     */
    @Mapping("/calcSummary")
    @SuperAdmin
    public ApiResult calcSummary(@Validated BizQueryMonitorQuery query) {
        return ApiResult.ok(bizCalcService.traceSummary(query));
    }
}
