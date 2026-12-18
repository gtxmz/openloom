package com.openloom.core.controller.bizData;

import com.openloom.common.annotation.Log;
import com.openloom.common.exception.PermissionException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.bizData.BizDataAggregateQuery;
import com.openloom.core.domain.bizData.BizDataDeleteSubmitDTO;
import com.openloom.core.domain.bizData.BizDataEditSubmitDTO;
import com.openloom.core.domain.bizData.BizDataExportPlanQuery;
import com.openloom.core.domain.bizData.BizDataExportQuery;
import com.openloom.core.domain.bizData.BizDataListPlanQuery;
import com.openloom.core.domain.bizData.BizDataLookupQuery;
import com.openloom.core.domain.bizData.BizDataPageQuery;
import com.openloom.core.domain.bizData.BizDataSaveDraftDTO;
import com.openloom.core.domain.bizData.BizDataSaveDTO;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.domain.dypage.ShareGrants;
import com.openloom.core.domain.flow.FlowDataChangePageQuery;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.bizQuery.IBizExportTaskService;
import com.openloom.core.service.bizQuery.IBizQueryPlanService;
import com.openloom.core.service.bizQuery.IBizQueryService;
import com.openloom.core.service.dypage.IDynamicPageService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

/**
 * 通用业务数据运行时接口：按数据模型配置即可读写业务数据（供设计器物料/动态页面调用）
 * 权限码按业务ID动态生成（biz:data:{businessId}:page|get|start|flowEdit|delete），在方法体内校验
 */
@Controller
@Mapping("/bizData")
@Post
@Valid
@XSlf4j
public class BizDataController {
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private IFlowQueryService flowQueryService;
    @Inject
    private IDynamicPageService dynamicPageService;
    @Inject
    private IBizQueryService bizQueryService;
    @Inject
    private IBizQueryPlanService bizQueryPlanService;
    @Inject
    private IBizExportTaskService bizExportTaskService;
    @Inject
    private IFileService fileService;

    /**
     * 业务数据分页（filters/orders 字段经模型白名单校验；需该业务的列表查询权限）
     */
    @Mapping("/page")
    public ApiResult page(@Validated BizDataPageQuery query) {
        checkBizPerm(bizDataService.getBusinessIdByModel(query.getModelId()), Perms.BIZ_PERM_TYPE_PAGE);
        return ApiResult.ok(bizQueryService.page(query));
    }

    /**
     * 业务数据详情（含内置字段；需该业务的表单详情查看权限或流程编辑权限，流程参与人豁免）
     */
    @Mapping("/get")
    public ApiResult get(@NotNull(message = "模型ID不能为空") Long modelId,
                         @NotNull(message = "数据ID不能为空") Long id) {
        checkGetPermOrParticipant(modelId, id);
        return ApiResult.ok(bizDataService.getDetail(modelId, id));
    }

    /**
     * 业务数据变更记录分页（详情页「数据变更」页签数据源；权限同详情查看）
     */
    @Mapping("/changes")
    public ApiResult changes(@Validated FlowDataChangePageQuery query) {
        checkGetPermOrParticipant(query.getModelId(), query.getDataId());
        return ApiResult.ok(flowQueryService.dataChanges(query));
    }

    /**
     * 新增业务数据（单据号自动生成；必须携带 startFlow 同事务发起流程；需该业务的发起流程权限）
     * 平台不允许无流程直接新增：需要「直接生效」的业务须配置无审批工作流（仅开始→结束）；
     * 分享页面一律只读，不提供任何业务数据写入口
     */
    @Mapping("/save")
    @Log(module = "业务数据", businessType = BusinessType.ADD_OR_UPDATE)
    public ApiResult save(@Validated BizDataSaveDTO dto) {
        AssertUtils.isFalse(AuthSupport.isShareContext(), "分享页面不支持写入业务数据");
        checkBizPerm(bizDataService.getBusinessIdByModel(dto.getModelId()), Perms.BIZ_PERM_TYPE_START);
        return ApiResult.ok(bizDataService.save(dto));
    }

    /**
     * 保存发起草稿（「新增 → 保存」：不建业务行、不做必填校验，只落未生效数据并创建 DRAFT 实例与发起人待办；
     * 需该业务的发起流程权限；分享页面不支持发起流程）
     */
    @Mapping("/saveDraft")
    @Log(module = "业务数据", businessType = BusinessType.ADD_OR_UPDATE)
    public ApiResult saveDraft(@Validated BizDataSaveDraftDTO dto) {
        AssertUtils.isFalse(AuthSupport.isShareContext(), "分享页面不支持发起流程");
        checkBizPerm(dto.getBusinessId(), Perms.BIZ_PERM_TYPE_START);
        return ApiResult.ok(bizDataService.saveDraft(dto));
    }

    /**
     * 流程编辑提交（对已有数据发起编辑流程，提交即落库；需该业务的流程编辑权限）
     * 数据存在活跃流程实例（进行中/已退回待重提交）时由服务层拒绝
     */
    @Mapping("/editSubmit")
    @Log(module = "业务数据", businessType = BusinessType.ADD_OR_UPDATE)
    public ApiResult editSubmit(@Validated BizDataEditSubmitDTO dto) {
        checkBizPerm(bizDataService.getBusinessIdByModel(dto.getModelId()), Perms.BIZ_PERM_TYPE_FLOW_EDIT);
        return ApiResult.ok(bizDataService.editSubmit(dto));
    }

    /**
     * 流程删除提交（对已有数据发起删除流程，审批通过后才删除数据；需该业务的删除权限）
     * 平台不允许无流程直接删除：数据存在活跃流程实例（进行中/已退回待重提交）时由服务层拒绝；
     * 分享页面一律只读，不提供任何业务数据写入口
     */
    @Mapping("/deleteSubmit")
    @Log(module = "业务数据", businessType = BusinessType.DELETE)
    public ApiResult deleteSubmit(@Validated BizDataDeleteSubmitDTO dto) {
        AssertUtils.isFalse(AuthSupport.isShareContext(), "分享页面不支持删除业务数据");
        checkBizPerm(bizDataService.getBusinessIdByModel(dto.getModelId()), Perms.BIZ_PERM_TYPE_DELETE);
        return ApiResult.ok(bizDataService.deleteSubmit(dto));
    }

    /**
     * 发起表单：绑工作流返回开始节点视图（按设备取PC/移动视图，含合并后schema），未绑返回按模型字段自动生成
     * 元数据接口不含业务数据（dataId 非空时返回现有数据行，属流程编辑场景）；page/get/start 等任一权限即可（列表物料挂载与详情页渲染均会调用）
     */
    @Mapping("/getStartForm")
    public ApiResult getStartForm(@NotNull(message = "业务ID不能为空") Long businessId, Long workflowId, Long dataId, String device) {
        checkAnyBizPerm(businessId);
        var form = bizDataService.getStartForm(businessId, workflowId, dataId, device);
        //视图来源时由 bizDesign 服务合并基础视图+overrides 得到最终schema（普通用户无权调 bizDesign 接口，故在此代取）
        if ("view".equals(form.getSource()) && form.getCode() != null) {
            form.setSchema(bizDesignService.getViewSchemaByCode(businessId, form.getCode(), form.getVersion()));
        }
        return ApiResult.ok(form);
    }

    /**
     * 视图schema（运行态视图表单按编码取视图结构：bizDesign 接口为超管门禁，普通用户在此代取）
     * 元数据接口不含业务数据，page/get/start 任一权限即可
     */
    @Mapping("/getViewSchema")
    public ApiResult getViewSchema(@NotNull(message = "业务ID不能为空") Long businessId,
                                   @NotBlank(message = "视图编码不能为空") String code, Integer version) {
        checkAnyBizPerm(businessId);
        return ApiResult.ok(bizDesignService.getViewSchemaByCode(businessId, code, version));
    }

    /**
     * 字段库内去重值（供业务列表查询下拉选项，列经模型白名单校验；需该业务的列表查询权限）
     */
    @Mapping("/searchOptions")
    public ApiResult searchOptions(@NotNull(message = "模型ID不能为空") Long modelId,
                                   @NotBlank(message = "字段名不能为空") String field) {
        checkBizPerm(bizDataService.getBusinessIdByModel(modelId), Perms.BIZ_PERM_TYPE_PAGE);
        return ApiResult.ok(bizQueryService.searchOptions(modelId, field));
    }

    /**
     * 选择器远程搜索（按查询方案取数；关键字为空返回空集合，需该业务的列表查询权限）
     */
    @Mapping("/lookup")
    public ApiResult lookup(@Validated BizDataLookupQuery query) {
        var modelId = bizQueryService.planModelId(query.getPlanId());
        checkBizPerm(bizDataService.getBusinessIdByModel(modelId), Perms.BIZ_PERM_TYPE_PAGE);
        return ApiResult.ok(bizQueryService.lookup(query));
    }

    /**
     * 发起列表导出任务（异步）：校验业务列表查询权限后创建任务并立即返回任务ID。
     * <p>列裁剪、注入条件校验与脚本导出能力声明均由服务层强校验；全局同一时刻仅允许一个导出任务，
     * 重复提交立即失败并提示被谁锁定。</p>
     *
     * @param query 导出请求（modelId 为空时按 planId 归属模型回填）
     * @return 任务ID
     */
    @Mapping("/exportStart")
    public Long exportStart(@Validated BizDataExportQuery query) {
        var modelId = query.getPlanId() == null ? query.getModelId()
                : bizQueryService.planModelId(query.getPlanId());
        AssertUtils.notNull(modelId, "模型ID不能为空");
        query.setModelId(modelId);
        checkBizPerm(bizDataService.getBusinessIdByModel(modelId), Perms.BIZ_PERM_TYPE_PAGE);
        return bizExportTaskService.exportStart(query);
    }

    /**
     * 查询本人进行中的导出任务（供导出设置弹窗轮询，约每2秒一次）
     *
     * @return 任务快照；无进行中任务或由他人发起时返回 null
     */
    @Mapping("/exportCurrent")
    public ApiResult exportCurrent() {
        return ApiResult.ok(bizExportTaskService.exportCurrent());
    }

    /**
     * 分页查询本人导出历史（创建时间倒序）
     *
     * @param query 分页参数
     * @return 历史任务分页
     */
    @Mapping("/exportHistory")
    public ApiResult exportHistory(@Validated PageInfo query) {
        return ApiResult.ok(bizExportTaskService.exportHistory(query));
    }

    /**
     * 一键清空本人导出历史（仅终态记录：删除托管文件与任务行，进行中任务不受影响）
     */
    @Mapping("/exportClear")
    @Log(module = "业务导出", businessType = BusinessType.DELETE)
    public void exportClear() {
        bizExportTaskService.exportClear();
    }

    /**
     * 下载本人已完成的导出文件（GET 新窗口直下数据流；文件由 IFileService 托管，经其流式回写响应）。
     * <p>下载不删文件：历史记录可重复下载，清空历史时才释放。</p>
     *
     * @param taskId 任务ID（query 传参，仅发起人本人可下载）
     */
    @Get
    @Mapping("/exportDownload")
    public void exportDownload(@NotNull(message = "任务ID不能为空") Long taskId) {
        var row = bizExportTaskService.exportDownload(taskId);
        fileService.readToResponse(row.getFileId(), Context.current(), true);
    }

    /**
     * 运行态导出方案选项（业务列表导出设置弹窗）：返回平台导出行数上限与请求清单内的导出方案摘要。
     * <p>只返回导出所需的列与上限，业务页据此展示方案选择与默认勾选，不接触方案的其它管理端配置；
     * 需该业务的列表查询权限（与导出、分页一致）。</p>
     */
    @Mapping("/exportPlans")
    public ApiResult exportPlans(@Validated BizDataExportPlanQuery query) {
        checkBizPerm(bizDataService.getBusinessIdByModel(query.getModelId()), Perms.BIZ_PERM_TYPE_PAGE);
        return ApiResult.ok(bizQueryService.exportPlanOptions(query));
    }

    /**
     * 运行态列表方案视图（业务列表组件）：返回方案能力声明与查询参数定义。
     * <p>只返回运行态渲染所需内容，不接触方案的设计端配置（取数方式、脚本/钩子绑定、导出列等）；
     * 需该业务的列表查询权限（与分页、导出方案一致）。</p>
     */
    @Mapping("/listPlanView")
    public ApiResult listPlanView(@Validated BizDataListPlanQuery query) {
        checkBizPerm(bizDataService.getBusinessIdByModel(query.getModelId()), Perms.BIZ_PERM_TYPE_PAGE);
        return ApiResult.ok(bizQueryPlanService.getListPlanView(query.getModelId(), query.getPlanId()));
    }

    /**
     * 聚合统计（只读指标；模型方式按库内计数，脚本方式执行聚合脚本；需该业务的列表查询权限）
     */
    @Mapping("/aggregate")
    public ApiResult aggregate(@Validated BizDataAggregateQuery query) {
        var modelId = query.getPlanId() == null ? query.getModelId()
                : bizQueryService.planModelId(query.getPlanId());
        AssertUtils.notNull(modelId, "模型ID不能为空");
        query.setModelId(modelId);
        checkBizPerm(bizDataService.getBusinessIdByModel(modelId), Perms.BIZ_PERM_TYPE_PAGE);
        return ApiResult.ok(bizQueryService.aggregate(query));
    }

    /**
     * 校验当前用户是否拥有指定业务的动态权限码（管理员清单含"*"整体放行）
     * 分享上下文下：写类型（发起/编辑/删除）一律拒绝（分享页只读），读类型改为校验业务是否在
     * 分享页schema声明集内（声明集外一律拒绝，防拿分享页ID探测其他数据）
     *
     * @param businessId 业务ID
     * @param type       权限点类型（page/get/start/flowEdit/delete）
     */
    private void checkBizPerm(Long businessId, String type) {
        var grants = currentShareGrants();
        if (grants != null) {
            AssertUtils.isFalse(isWritePermType(type), "分享页面不支持写入业务数据");
            AssertUtils.isTrue(grants.getBusinessIds().contains(businessId), "分享页面无权访问该业务数据");
            return;
        }
        var perm = Perms.bizDataPerm(businessId, type);
        if (!AuthSupport.hasPerm(perm)) {
            throw new PermissionException(perm);
        }
    }

    /**
     * 权限点是否属于写类型（分享上下文据此拒绝全部写操作）
     *
     * @param type 权限点类型
     * @return 发起/编辑/删除返回 true
     */
    private static boolean isWritePermType(String type) {
        return Perms.BIZ_PERM_TYPE_START.equals(type)
                || Perms.BIZ_PERM_TYPE_FLOW_EDIT.equals(type)
                || Perms.BIZ_PERM_TYPE_DELETE.equals(type);
    }

    /**
     * 校验当前用户对指定业务数据的详情查看权：get/flowEdit码 或 流程参与人（发起/办理/抄送过该数据关联实例）任一满足
     * 分享上下文下改为校验模型是否在分享页schema声明集内
     *
     * @param modelId 数据模型ID
     * @param id      数据ID
     */
    private void checkGetPermOrParticipant(Long modelId, Long id) {
        var grants = currentShareGrants();
        if (grants != null) {
            AssertUtils.isTrue(grants.getModelIds().contains(modelId), "分享页面无权访问该模型数据");
            return;
        }
        var businessId = bizDataService.getBusinessIdByModel(modelId);
        if (AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_FLOW_EDIT))
                || flowQueryService.isDataParticipant(modelId, id)) {
            return;
        }
        throw new PermissionException(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET));
    }

    /**
     * 校验当前用户对指定业务持有 page/get/start/flowEdit/delete 任一动态权限码（元数据接口用）
     * 分享上下文下改为校验业务是否在分享页schema声明集内
     *
     * @param businessId 业务ID
     */
    private void checkAnyBizPerm(Long businessId) {
        var grants = currentShareGrants();
        if (grants != null) {
            AssertUtils.isTrue(grants.getBusinessIds().contains(businessId), "分享页面无权访问该业务数据");
            return;
        }
        if (AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_PAGE))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_START))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_FLOW_EDIT))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_DELETE))) {
            return;
        }
        throw new PermissionException(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_PAGE));
    }

    /**
     * 获取当前分享访问上下文的schema声明集（非分享上下文返回null，走正常权限校验）
     *
     * @return 分享声明集或null
     */
    private ShareGrants currentShareGrants() {
        return AuthSupport.isShareContext() ? dynamicPageService.getShareGrants(AuthSupport.getSharePageId()) : null;
    }
}
