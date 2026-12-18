package com.openloom.core.controller.bizDesign;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.bizDesign.BizViewVersionPageQuery;
import com.openloom.core.domain.bizDesign.BizWorkflowVersionPageQuery;
import com.openloom.core.domain.bizDesign.BizPrintTemplateVersionPageQuery;
import com.openloom.core.domain.bizDesign.DataModelImportDTO;
import com.openloom.core.domain.bizDesign.DialectIndexCapabilityDTO;
import com.openloom.core.domain.bizDesign.DialectTextFieldLimitDTO;
import com.openloom.core.domain.bizDesign.ImportTableDTO;
import com.openloom.core.domain.bizDesign.ModelColumnDTO;
import com.openloom.core.domain.bizDesign.ModelIndex;
import com.openloom.core.domain.bizDesign.ModelRefViewDTO;
import com.openloom.core.domain.bizDesign.ModelStructureDiffDTO;
import com.openloom.core.domain.bizDesign.ModelSyncResultDTO;
import com.openloom.core.domain.bizDesign.ModelSyncStateDTO;
import com.openloom.core.domain.bizDesign.SysBizDataModelDTO;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldDTO;
import com.openloom.core.domain.bizDesign.SysBizDataModelListDTO;
import com.openloom.core.domain.bizDesign.SysBizScriptDTO;
import com.openloom.core.domain.bizDesign.SysBizViewDTO;
import com.openloom.core.domain.bizDesign.SysBizViewVersionDTO;
import com.openloom.core.domain.bizDesign.SysBizWorkflowDTO;
import com.openloom.core.domain.bizDesign.SysBizWorkflowVersionDTO;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateDTO;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateVersionDTO;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateRefDTO;
import com.openloom.core.domain.bizDesign.ViewConfig;
import com.openloom.core.domain.bizDesign.ViewRefRebuildResultDTO;
import com.openloom.core.domain.bizDesign.ViewSourceColumnDTO;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.service.bizDesign.IBizDesignService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;
import java.util.Map;

@Controller
@Mapping("/bizDesign")
@Valid
@XSlf4j
@SuperAdmin
public class BizDesignController {
    @Inject
    private IBizDesignService bizDesignService;

    @Mapping("/getDataModelList")
    public List<SysBizDataModelDTO> getDataModelList(Long businessId) {
        return bizDesignService.getDataModelList(businessId);
    }

    @Mapping("/getAllDataModelList")
    public List<SysBizDataModelListDTO> getAllDataModelList() {
        return bizDesignService.getAllDataModelList();
    }

    @Mapping("/addOrUpdateDataModel")
    public void addOrUpdateDataModel(SysBizDataModelDTO dto) {
        bizDesignService.addOrUpdateDataModel(dto);
    }

    @Mapping("/previewViewSql")
    public String previewViewSql(String viewName, ViewConfig viewConfig) {
        return bizDesignService.previewViewSql(viewName, viewConfig);
    }

    @Mapping("/listImportTables")
    public List<ImportTableDTO> listImportTables() {
        return bizDesignService.listImportTables();
    }

    @Mapping("/importDataModelFromTable")
    public Long importDataModelFromTable(DataModelImportDTO dto) {
        return bizDesignService.importDataModelFromTable(dto);
    }

    /**
     * 从表结构刷新模型字段配置（系统平台表只读模型的字段配置唯一变更途径）
     */
    @Mapping("/refreshModelFromTable")
    public void refreshModelFromTable(Long modelId) {
        bizDesignService.refreshModelFromTable(modelId);
    }

    @Log(module = "业务设计-数据模型", businessType = BusinessType.DELETE)
    @Mapping("/deleteDataModel")
    public void deleteDataModel(Long modelId, Boolean dropTable) {
        bizDesignService.deleteDataModel(modelId, dropTable);
    }

    @Mapping("/getModelFieldList")
    public List<SysBizDataModelFieldDTO> getModelFieldList(Long modelId) {
        return bizDesignService.getModelFieldList(modelId);
    }

    @Mapping("/getModelFieldListForForm")
    public List<SysBizDataModelFieldDTO> getModelFieldListForForm(Long modelId) {
        return bizDesignService.getModelFieldListForForm(modelId);
    }

    @Mapping("/getRefAttrFields")
    public List<SysBizDataModelFieldDTO> getRefAttrFields(Long modelId) {
        return bizDesignService.getRefAttrFields(modelId);
    }

    @Mapping("/addOrUpdateModelField")
    public void addOrUpdateModelField(SysBizDataModelFieldDTO dto) {
        bizDesignService.addOrUpdateModelField(dto);
    }

    @Log(module = "业务设计-模型字段", businessType = BusinessType.DELETE)
    @Mapping("/deleteModelField")
    public void deleteModelField(Long fieldId) {
        bizDesignService.deleteModelField(fieldId);
    }

    @Mapping("/getModelColumns")
    public List<ModelColumnDTO> getModelColumns(Long modelId) {
        return bizDesignService.getModelColumns(modelId);
    }

    @Mapping("/listTableColumns")
    public List<ViewSourceColumnDTO> listTableColumns(String tableName) {
        return bizDesignService.listTableColumns(tableName);
    }

    @Mapping("/getIndexCapability")
    public DialectIndexCapabilityDTO getIndexCapability() {
        return bizDesignService.getIndexCapability();
    }

    @Mapping("/getTextFieldLimit")
    public DialectTextFieldLimitDTO getTextFieldLimit() {
        return bizDesignService.getTextFieldLimit();
    }

    @Mapping("/saveModelIndexes")
    public void saveModelIndexes(Long modelId, List<ModelIndex> indexes) {
        bizDesignService.saveModelIndexes(modelId, indexes);
    }

    @Mapping("/syncDataModelTable")
    public ModelSyncResultDTO syncDataModelTable(Long modelId) {
        return bizDesignService.syncDataModelTable(modelId);
    }

    @Mapping("/getModelSyncState")
    public List<ModelSyncStateDTO> getModelSyncState(List<Long> modelIds) {
        return bizDesignService.getModelSyncState(modelIds);
    }

    /**
     * 查询数据模型定义与数据库实际表/视图结构的差异（只读：不执行任何 DDL，也不修改字段配置）
     */
    @Mapping("/getModelStructureDiff")
    public ModelStructureDiffDTO getModelStructureDiff(Long modelId) {
        return bizDesignService.getModelStructureDiff(modelId);
    }

    /**
     * 查询模型（fieldKey 为空）或其字段（fieldKey 非空）被哪些模块/业务下的视图与工作流引用，供改动前评估影响面
     */
    @Mapping("/getModelReferences")
    public List<ModelRefViewDTO> getModelReferences(Long modelId, String fieldKey) {
        return bizDesignService.getModelReferences(modelId, fieldKey);
    }

    /**
     * 全量重建视图引用反向表（compare=true 时顺带比对反向表与旧的全量扫描口径是否等价）
     */
    @Mapping("/rebuildViewRefs")
    public ViewRefRebuildResultDTO rebuildViewRefs(Boolean compare) {
        return bizDesignService.rebuildViewRefs(Boolean.TRUE.equals(compare));
    }

    /**
     * 全量重建工作流引用反向表（结论看应用日志）
     */
    @Mapping("/rebuildWorkflowRefs")
    public void rebuildWorkflowRefs() {
        bizDesignService.rebuildWorkflowRefs();
    }

    @Mapping("/getViewList")
    public List<SysBizViewDTO> getViewList(Long businessId) {
        return bizDesignService.getViewList(businessId);
    }

    @Mapping("/getBaseViewList")
    public List<SysBizViewDTO> getBaseViewList(Long businessId, String platform) {
        return bizDesignService.getBaseViewList(businessId, platform);
    }

    @Mapping("/getDerivedViewList")
    public List<SysBizViewDTO> getDerivedViewList(Long businessId, Long baseViewId) {
        return bizDesignService.getDerivedViewList(businessId, baseViewId);
    }

    @Mapping("/addOrUpdateView")
    public void addOrUpdateView(SysBizViewDTO dto) {
        bizDesignService.addOrUpdateView(dto);
    }

    @Mapping("/getViewSchema")
    public Map<String, Object> getViewSchema(Long viewId) {
        return bizDesignService.getViewSchema(viewId);
    }

    @Mapping("/getViewSchemaByCode")
    public Map<String, Object> getViewSchemaByCode(Long businessId, String code, Integer version) {
        return bizDesignService.getViewSchemaByCode(businessId, code, version);
    }

    @Mapping("/getViewVersions")
    public VersionListDTO<SysBizViewVersionDTO> getViewVersions(BizViewVersionPageQuery query) {
        return bizDesignService.getViewVersions(query);
    }

    @Mapping("/saveViewAsNewVersion")
    public void saveViewAsNewVersion(SysBizViewDTO dto) {
        bizDesignService.saveViewAsNewVersion(dto);
    }

    @Mapping("/restoreViewVersion")
    public void restoreViewVersion(Long viewId, Integer version) {
        bizDesignService.restoreViewVersion(viewId, version);
    }

    @Log(module = "业务设计-业务视图版本", businessType = BusinessType.DELETE)
    @Mapping("/deleteViewVersion")
    public void deleteViewVersion(Long viewId, Integer version) {
        bizDesignService.deleteViewVersion(viewId, version);
    }

    @Log(module = "业务设计-业务视图", businessType = BusinessType.DELETE)
    @Mapping("/deleteView")
    public void deleteView(Long viewId) {
        bizDesignService.deleteView(viewId);
    }

    @Mapping("/getScriptList")
    public List<SysBizScriptDTO> getScriptList(Long businessId) {
        return bizDesignService.getScriptList(businessId);
    }

    @Mapping("/addOrUpdateScript")
    public void addOrUpdateScript(SysBizScriptDTO dto) {
        bizDesignService.addOrUpdateScript(dto);
    }

    @Log(module = "业务设计-业务脚本", businessType = BusinessType.DELETE)
    @Mapping("/deleteScript")
    public void deleteScript(Long scriptId) {
        bizDesignService.deleteScript(scriptId);
    }

    @Mapping("/getWorkflowList")
    public List<SysBizWorkflowDTO> getWorkflowList(Long businessId) {
        return bizDesignService.getWorkflowList(businessId);
    }

    @Mapping("/addOrUpdateWorkflow")
    public void addOrUpdateWorkflow(SysBizWorkflowDTO dto) {
        bizDesignService.addOrUpdateWorkflow(dto);
    }

    @Log(module = "业务设计-工作流", businessType = BusinessType.DELETE)
    @Mapping("/deleteWorkflow")
    public void deleteWorkflow(Long workflowId) {
        bizDesignService.deleteWorkflow(workflowId);
    }

    @Mapping("/getWorkflowDetail")
    public Map<String, Object> getWorkflowDetail(Long workflowId) {
        return bizDesignService.getWorkflowDetail(workflowId);
    }

    @Mapping("/getWorkflowVersions")
    public EasyPageResult<SysBizWorkflowVersionDTO> getWorkflowVersions(BizWorkflowVersionPageQuery query) {
        return bizDesignService.getWorkflowVersions(query);
    }

    @Mapping("/publishWorkflow")
    public List<String> publishWorkflow(Long workflowId, String mode, String description) {
        return bizDesignService.publishWorkflow(workflowId, mode, description);
    }

    @Mapping("/rollbackWorkflow")
    public void rollbackWorkflow(Long workflowId, Integer version) {
        bizDesignService.rollbackWorkflow(workflowId, version);
    }

    @Mapping("/saveWorkflowVersion")
    public void saveWorkflowVersion(Long workflowId, Integer version, String definition, String description) {
        bizDesignService.saveWorkflowVersion(workflowId, version, definition, description);
    }

    // ==================== 打印模板 ====================
    // 运行态接口（发现可用模板、渲染打印数据）在 BizPrintRuntimeController：业务用户也要用，不能限定超管

    @Mapping("/getPrintTemplate")
    public SysBizPrintTemplateDTO getPrintTemplate(Long templateId) {
        return bizDesignService.getPrintTemplate(templateId);
    }

    @Mapping("/addOrUpdatePrintTemplate")
    public void addOrUpdatePrintTemplate(@Validated @NotNull(message = "请求参数不能为空") SysBizPrintTemplateDTO dto) {
        bizDesignService.addOrUpdatePrintTemplate(dto);
    }

    @Log(module = "业务设计-打印模板", businessType = BusinessType.DELETE)
    @Mapping("/deletePrintTemplate")
    public void deletePrintTemplate(Long templateId) {
        bizDesignService.deletePrintTemplate(templateId);
    }

    @Mapping("/savePrintTemplateAsNewVersion")
    public void savePrintTemplateAsNewVersion(@Validated @NotNull(message = "请求参数不能为空") SysBizPrintTemplateDTO dto) {
        bizDesignService.savePrintTemplateAsNewVersion(dto);
    }

    @Mapping("/restorePrintTemplateVersion")
    public void restorePrintTemplateVersion(Long templateId, Integer version) {
        bizDesignService.restorePrintTemplateVersion(templateId, version);
    }

    @Log(module = "业务设计-打印模板版本", businessType = BusinessType.DELETE)
    @Mapping("/deletePrintTemplateVersion")
    public void deletePrintTemplateVersion(Long templateId, Integer version) {
        bizDesignService.deletePrintTemplateVersion(templateId, version);
    }

    @Mapping("/getPrintTemplateVersions")
    public VersionListDTO<SysBizPrintTemplateVersionDTO> getPrintTemplateVersions(BizPrintTemplateVersionPageQuery query) {
        return bizDesignService.getPrintTemplateVersions(query);
    }

    @Mapping("/getPrintTemplateByCode")
    public ApiResult getPrintTemplateByCode(Long businessId, String code, Integer version) {
        return ApiResult.ok(null, bizDesignService.getPrintTemplateByCode(businessId, code, version));
    }

    @Mapping("/bindPrintTemplate")
    public void bindPrintTemplate(@Validated @NotNull(message = "请求参数不能为空") SysBizPrintTemplateRefDTO dto) {
        bizDesignService.bindPrintTemplate(dto);
    }

    @Log(module = "业务设计-打印模板绑定", businessType = BusinessType.DELETE)
    @Mapping("/unbindPrintTemplate")
    public void unbindPrintTemplate(Long refId) {
        bizDesignService.unbindPrintTemplate(refId);
    }

    @Mapping("/getPrintTemplateRefs")
    public List<SysBizPrintTemplateRefDTO> getPrintTemplateRefs(Long templateId) {
        return bizDesignService.getPrintTemplateRefs(templateId);
    }
}
