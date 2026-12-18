package com.openloom.core.controller.bizQuery;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.bizQuery.BizQueryPlanDTO;
import com.openloom.core.domain.bizQuery.BizQueryByIdsStatusDTO;
import com.openloom.core.domain.bizQuery.BizQueryPlanListDTO;
import com.openloom.core.domain.bizQuery.BizQueryPlanPageSortQuery;
import com.openloom.core.domain.bizQuery.BizQueryPlanSortQuery;
import com.openloom.core.service.bizQuery.IBizQueryPlanService;
import com.openloom.core.service.bizQuery.IBizQueryService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * 业务查询方案：按模型 + 读场景配置取数方式与能力声明（平台设计端使用）。
 */
@Controller
@Mapping("/bizQueryPlan")
@Post
@XSlf4j
public class BizQueryPlanController {
    @Inject
    private IBizQueryPlanService bizQueryPlanService;
    @Inject
    private IBizQueryService bizQueryService;

    /**
     * 查询方案分页列表
     */
    @Mapping("/getPageList")
    @AuthPerm(Perms.BIZ_QUERY_PLAN_VIEW)
    public EasyPageResult<BizQueryPlanListDTO> getPageList(BizQueryPlanPageSortQuery query) {
        return bizQueryPlanService.getPageList(query);
    }

    /**
     * 查询方案列表（不分页，按场景/排序号）
     */
    @Mapping("/getList")
    @AuthPerm(Perms.BIZ_QUERY_PLAN_VIEW)
    public List<BizQueryPlanListDTO> getList(BizQueryPlanSortQuery query) {
        return bizQueryPlanService.getList(query);
    }

    /**
     * 查询某模型下的全部方案（读取设置页左侧清单）
     */
    @Mapping("/getModelPlans")
    @AuthPerm(Perms.BIZ_QUERY_PLAN_VIEW)
    public List<BizQueryPlanListDTO> getModelPlans(@NotNull(message = "数据模型ID不能为空") Long modelId) {
        return bizQueryPlanService.getModelPlans(modelId);
    }

    /**
     * 查询方案详情
     */
    @Mapping("/getById")
    @AuthPerm(Perms.BIZ_QUERY_PLAN_VIEW)
    public BizQueryPlanDTO getById(@NotNull(message = "id不能为空") Long id) {
        return bizQueryPlanService.getById(id);
    }

    /**
     * 被引用模型的按标识批量取数解析状态（引用字段属性显示「正常/不可用」）
     */
    @Mapping("/getByIdsStatus")
    @AuthPerm(Perms.BIZ_QUERY_PLAN_VIEW)
    public BizQueryByIdsStatusDTO getByIdsStatus(@NotNull(message = "数据模型ID不能为空") Long modelId) {
        return bizQueryPlanService.getByIdsStatus(modelId);
    }

    /**
     * 平台导出行数硬上限（导出方案弹窗的上限输入框 max 与占位提示取值）
     */
    @Mapping("/exportLimit")
    @AuthPerm(Perms.BIZ_QUERY_PLAN_VIEW)
    public Integer exportLimit() {
        return bizQueryService.exportLimit();
    }

    /**
     * 新增或更新查询方案
     */
    @Mapping("/addOrUpdate")
    @AuthPerm(Perms.BIZ_QUERY_PLAN_EDIT)
    @Log(module = "业务查询方案", businessType = BusinessType.ADD_OR_UPDATE)
    public void addOrUpdate(@Validated @NotNull(message = "参数不能为空") BizQueryPlanDTO dto) {
        bizQueryPlanService.addOrUpdate(dto);
    }

    /**
     * 删除查询方案
     */
    @Mapping("/delete")
    @AuthPerm(Perms.BIZ_QUERY_PLAN_EDIT)
    @Log(module = "业务查询方案", businessType = BusinessType.DELETE)
    public void delete(@NotNull(message = "id不能为空") Long id) {
        bizQueryPlanService.delete(id);
    }

    /**
     * 启用/停用查询方案
     */
    @Mapping("/updateEnabled")
    @AuthPerm(Perms.BIZ_QUERY_PLAN_EDIT)
    @Log(module = "业务查询方案", businessType = BusinessType.UPDATE)
    public void updateEnabled(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "启用状态不能为空") Boolean enabled) {
        bizQueryPlanService.updateEnabled(id, enabled);
    }
}
