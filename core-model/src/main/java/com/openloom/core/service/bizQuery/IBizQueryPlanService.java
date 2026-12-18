package com.openloom.core.service.bizQuery;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.bizQuery.BizExportPlanOption;
import com.openloom.core.domain.bizQuery.BizQueryByIdsStatusDTO;
import com.openloom.core.domain.bizQuery.BizQueryPlanDTO;
import com.openloom.core.domain.bizQuery.BizQueryPlanListDTO;
import com.openloom.core.domain.bizQuery.BizQueryPlanPageSortQuery;
import com.openloom.core.domain.bizQuery.BizQueryPlanRuntimeView;
import com.openloom.core.domain.bizQuery.BizQueryPlanSortQuery;

import java.util.List;

/**
 * 业务查询方案服务：维护“模型 + 读场景”到取数方式（模型直查/脚本/钩子）的绑定配置。
 * <p>方案只存脚本ID，运行期解析脚本当前版本，因此脚本发布与回滚对所有绑定方案即时生效。</p>
 */
public interface IBizQueryPlanService {
    /**
     * 查询方案分页列表
     *
     * @param query 分页与筛选条件
     * @return 方案分页结果
     */
    EasyPageResult<BizQueryPlanListDTO> getPageList(BizQueryPlanPageSortQuery query);

    /**
     * 查询方案列表（不分页）
     *
     * @param query 筛选条件
     * @return 方案列表
     */
    List<BizQueryPlanListDTO> getList(BizQueryPlanSortQuery query);

    /**
     * 查询某数据模型下配置的全部方案（按场景、排序号升序）
     *
     * @param modelId 数据模型ID
     * @return 方案列表
     */
    List<BizQueryPlanListDTO> getModelPlans(Long modelId);

    /**
     * 运行态导出方案摘要（业务列表导出设置弹窗使用）：只返回指定模型下、请求清单内命中且为导出场景的方案。
     * <p>删除或改场景的方案静默忽略，业务页因此拿不到其它场景方案的任何配置。</p>
     *
     * @param modelId 数据模型ID
     * @param planIds 导出方案ID清单（组件属性面板绑定值，结果按此顺序返回）
     * @return 导出方案摘要列表
     */
    List<BizExportPlanOption> getExportPlanOptions(Long modelId, List<Long> planIds);

    /**
     * 查询方案详情（含能力、参数与跨模型声明）
     *
     * @param id 方案ID
     * @return 方案详情
     */
    BizQueryPlanDTO getById(Long id);

    /**
     * 运行态列表方案视图：只返回能力声明与查询参数定义，供业务列表组件渲染入口与参数区。
     * <p>方案须归属指定模型、已启用且为列表场景，否则按配置异常拒绝（与列表分页的解析口径一致）。</p>
     *
     * @param modelId 数据模型ID
     * @param planId  列表方案ID
     * @return 运行态方案视图
     */
    BizQueryPlanRuntimeView getListPlanView(Long modelId, Long planId);

    /**
     * 取模型在某读场景下默认启用的方案（按排序号取第一个），供统一读服务解析取数方式
     *
     * @param modelId 数据模型ID
     * @param scene   读场景
     * @return 方案详情，未配置时返回null
     */
    BizQueryPlanDTO getByModelAndScene(Long modelId, String scene);

    /**
     * 判断模型在指定读场景下是否存在启用中的脚本方式方案
     * <p>列表筛选下拉据此关掉库内去重值通道：脚本取数结果与库内去重值口径不一致，
     * 混用会让筛选项与实际结果对不上。</p>
     *
     * @param modelId 数据模型ID
     * @param scene   读场景
     * @return true=存在启用中的脚本方案
     */
    boolean hasEnabledScriptPlan(Long modelId, String scene);

    /**
     * 被引用模型的按标识批量取数解析状态（引用字段属性显示「正常/不可用」用）
     * <p>未配置方案或方案为模型直查时可用；方案为脚本方式但脚本已删除/停用/无生效版本时不可用。</p>
     *
     * @param modelId 数据模型ID
     * @return 解析状态
     */
    BizQueryByIdsStatusDTO getByIdsStatus(Long modelId);

    /**
     * 新增或更新查询方案（名称同模型同场景唯一；BY_IDS场景同模型唯一；脚本方式仅可绑定已发布脚本）
     *
     * @param dto 方案配置
     */
    void addOrUpdate(BizQueryPlanDTO dto);

    /**
     * 删除查询方案
     *
     * @param id 方案ID
     */
    void delete(Long id);

    /**
     * 启用/停用查询方案
     *
     * @param id      方案ID
     * @param enabled 是否启用
     */
    void updateEnabled(Long id, Boolean enabled);
}
