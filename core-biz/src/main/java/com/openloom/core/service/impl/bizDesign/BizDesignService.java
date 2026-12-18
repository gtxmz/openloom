package com.openloom.core.service.impl.bizDesign;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelEntityProxy;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.*;

/**
 * 业务设计服务实现（数据模型 / 模型字段 / 视图 / 脚本 / 工作流）
 */
@Component
@Valid
@Slf4j
public class BizDesignService extends BaseService<SysBizDataModelEntity, SysBizDataModelEntityProxy> implements IBizDesignService, TableSyncProvider, ISeedImportService {

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysBizDataModelEntity.class, SysBizScriptEntity.class,
            SysBizViewEntity.class, SysBizViewVersionEntity.class, SysBizWorkflowEntity.class, SysBizWorkflowVersionEntity.class,
            SysBizPrintTemplateEntity.class, SysBizPrintTemplateVersionEntity.class, SysBizPrintTemplateRefEntity.class};

    @Inject
    private ICacheService cacheService;

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysBizDataModelEntity.class, SysBizDataModelFieldEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) SeedImportSupport.insertBatch(db, rows);
        var tags = entityType == SysBizDataModelEntity.class
                ? CacheKey.BIZ_MODEL_LIST_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG
                : CacheKey.BIZ_MODEL_FIELD_LIST_TAG;
        afterTranCommit(() -> OpenloomCacheExecutor.remove(cacheService, null, tags));
        return inserted;
    }

    @Inject
    private BizDesignDbViewModelService dbViewModelService;

    @Inject
    private BizDesignFieldService fieldService;

    @Inject
    private BizDesignFlowService flowService;

    @Inject
    private BizDesignFlowPublishService flowPublishService;

    @Inject
    private BizDesignModelService modelService;

    @Inject
    private BizDesignPrintService printService;

    @Inject
    private BizDesignRefScanService refScanService;

    @Inject
    private BizDesignTableSyncService tableSyncService;

    @Inject
    private BizDesignViewVersionService viewVersionService;

    @Override
    public Class<?>[] syncTables() {
        return modelService.syncTables();
    }

    @Override
    @Cache(key = CacheKey.BIZ_MODEL_LIST + "${businessId}", seconds = 3600, tags = CacheKey.BIZ_MODEL_LIST_TAG)
    public List<SysBizDataModelDTO> getDataModelList(@NotNull(message = "业务ID不能为空") Long businessId) {
        return modelService.getDataModelList(businessId);
    }

    @Override
    @Cache(key = CacheKey.BIZ_MODEL_LIST_ALL, seconds = 3600, tags = CacheKey.BIZ_MODEL_LIST_TAG)
    public List<SysBizDataModelListDTO> getAllDataModelList() {
        return modelService.getAllDataModelList();
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_MODEL_EDIT, name = "数据模型")
    @CacheRemove(tags = CacheKey.BIZ_MODEL_LIST_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Transaction
    public void addOrUpdateDataModel(@Validated @NotNull(message = "请求参数不能为空") SysBizDataModelDTO dto) {
        modelService.addOrUpdateDataModel(dto);
    }

    @Override
    public List<ImportTableDTO> listImportTables() {
        return modelService.listImportTables();
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_MODEL_EDIT, name = "数据模型")
    @CacheRemove(tags = CacheKey.BIZ_MODEL_LIST_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Transaction
    public Long importDataModelFromTable(@Validated @NotNull(message = "请求参数不能为空") DataModelImportDTO dto) {
        return modelService.importDataModelFromTable(dto);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_MODEL_EDIT, name = "数据模型")
    @CacheRemove(tags = CacheKey.BIZ_MODEL_LIST_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Transaction
    public void refreshModelFromTable(@NotNull(message = "模型ID不能为空") Long modelId) {
        modelService.refreshModelFromTable(modelId);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_MODEL_EDIT, name = "数据模型")
    @CacheRemove(tags = CacheKey.BIZ_MODEL_LIST_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Transaction
    public void deleteDataModel(@NotNull(message = "模型ID不能为空") Long modelId,
                                @NotNull(message = "是否删除物理表不能为空") Boolean dropTable) {
        modelService.deleteDataModel(modelId, dropTable);
    }

    @Override
    @Cache(key = CacheKey.BIZ_MODEL_FIELD_LIST + "${modelId}", seconds = 3600, tags = CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    public List<SysBizDataModelFieldDTO> getModelFieldList(@NotNull(message = "模型ID不能为空") Long modelId) {
        return modelService.getModelFieldList(modelId);
    }

    @Override
    public List<SysBizDataModelFieldDTO> getModelFieldListForForm(@NotNull(message = "模型ID不能为空") Long modelId) {
        return fieldService.getModelFieldListForForm(modelId);
    }

    @Override
    public List<SysBizDataModelFieldDTO> getRefAttrFields(@NotNull(message = "模型ID不能为空") Long modelId) {
        return fieldService.getRefAttrFields(modelId);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_FIELD_EDIT, name = "模型字段")
    @CacheRemove(tags = CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    public void addOrUpdateModelField(@Validated @NotNull(message = "请求参数不能为空") SysBizDataModelFieldDTO dto) {
        fieldService.addOrUpdateModelField(dto);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_FIELD_EDIT, name = "模型字段")
    @CacheRemove(tags = CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    public void deleteModelField(@NotNull(message = "字段ID不能为空") Long fieldId) {
        fieldService.deleteModelField(fieldId);
    }

    @Override
    public List<ModelColumnDTO> getModelColumns(@NotNull(message = "模型ID不能为空") Long modelId) {
        return fieldService.getModelColumns(modelId);
    }

    @Override
    public List<ViewSourceColumnDTO> listTableColumns(String tableName) {
        return tableSyncService.listTableColumns(tableName);
    }

    @Override
    public DialectIndexCapabilityDTO getIndexCapability() {
        return tableSyncService.getIndexCapability();
    }

    @Override
    public DialectTextFieldLimitDTO getTextFieldLimit() {
        return tableSyncService.getTextFieldLimit();
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_MODEL_EDIT, name = "数据模型")
    @CacheRemove(tags = CacheKey.BIZ_MODEL_LIST_TAG)
    @Transaction
    public void saveModelIndexes(@NotNull(message = "模型ID不能为空") Long modelId, List<ModelIndex> indexes) {
        tableSyncService.saveModelIndexes(modelId, indexes);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_MODEL_EDIT, name = "数据模型")
    @CacheRemove(tags = CacheKey.BIZ_MODEL_FIELD_LIST_TAG + "," + CacheKey.BIZ_MODEL_LIST_TAG)
    public ModelSyncResultDTO syncDataModelTable(@NotNull(message = "模型ID不能为空") Long modelId) {
        return tableSyncService.syncDataModelTable(modelId);
    }

    @Override
    public List<ModelSyncStateDTO> getModelSyncState(@NotNull(message = "模型ID不能为空") List<Long> modelIds) {
        return tableSyncService.getModelSyncState(modelIds);
    }

    @Override
    public ModelStructureDiffDTO getModelStructureDiff(@NotNull(message = "模型ID不能为空") Long modelId) {
        return tableSyncService.getModelStructureDiff(modelId);
    }

    @Override
    public String previewViewSql(String viewName, ViewConfig viewConfig) {
        return dbViewModelService.previewViewSql(viewName, viewConfig);
    }

    @Override
    public List<ModelRefViewDTO> getModelReferences(@NotNull(message = "模型ID不能为空") Long modelId, String fieldKey) {
        return refScanService.getModelReferences(modelId, fieldKey);
    }

    @Override
    @Lock(value = LockKey.BIZ_VIEW_REF_REBUILD, name = "视图引用反向表")
    @CacheRemove(tags = CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    public ViewRefRebuildResultDTO rebuildViewRefs(boolean compare) {
        return refScanService.rebuildViewRefs(compare);
    }

    @Override
    @Lock(value = LockKey.BIZ_WORKFLOW_REF_REBUILD, name = "工作流引用反向表")
    public void rebuildWorkflowRefs() {
        refScanService.rebuildWorkflowRefs();
    }

    @Override
    @Cache(key = CacheKey.BIZ_VIEW + "${businessId}", seconds = 3600, tags = CacheKey.BIZ_VIEW_TAG)
    public List<SysBizViewDTO> getViewList(@NotNull(message = "业务ID不能为空") Long businessId) {
        return viewVersionService.getViewList(businessId);
    }

    @Override
    @Cache(key = CacheKey.BIZ_VIEW + "${businessId}:base:${platform}", seconds = 3600, tags = CacheKey.BIZ_VIEW_TAG)
    public List<SysBizViewDTO> getBaseViewList(@NotNull(message = "业务ID不能为空") Long businessId,
                                               @NotBlank(message = "平台不能为空") String platform) {
        return viewVersionService.getBaseViewList(businessId, platform);
    }

    @Override
    @Cache(key = CacheKey.BIZ_VIEW + "${businessId}:derived:${baseViewId}", seconds = 3600, tags = CacheKey.BIZ_VIEW_TAG)
    public List<SysBizViewDTO> getDerivedViewList(@NotNull(message = "业务ID不能为空") Long businessId,
                                                  @NotNull(message = "基础视图ID不能为空") Long baseViewId) {
        return viewVersionService.getDerivedViewList(businessId, baseViewId);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_VIEW_EDIT, name = "视图")
    @CacheRemove(tags = CacheKey.BIZ_VIEW_TAG + "," + CacheKey.BIZ_SCHEMA_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Transaction
    public void addOrUpdateView(@Validated @NotNull(message = "请求参数不能为空") SysBizViewDTO dto) {
        viewVersionService.addOrUpdateView(dto);
    }

    @Override
    @Cache(key = CacheKey.BIZ_SCHEMA + "${viewId}", seconds = 3600, tags = CacheKey.BIZ_SCHEMA_TAG)
    public Map<String, Object> getViewSchema(@NotNull(message = "视图ID不能为空") Long viewId) {
        return viewVersionService.getViewSchema(viewId);
    }

    @Override
    @Cache(key = CacheKey.BIZ_SCHEMA + "${businessId}:${code}:${version}", seconds = 3600, tags = CacheKey.BIZ_SCHEMA_TAG)
    public Map<String, Object> getViewSchemaByCode(@NotNull(message = "业务ID不能为空") Long businessId,
                                                   @NotBlank(message = "视图编码不能为空") String code,
                                                   Integer version) {
        return viewVersionService.getViewSchemaByCode(businessId, code, version);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_VIEW_EDIT, name = "视图")
    @CacheRemove(tags = CacheKey.BIZ_VIEW_TAG + "," + CacheKey.BIZ_SCHEMA_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Transaction
    public void saveViewAsNewVersion(@Validated @NotNull(message = "请求参数不能为空") SysBizViewDTO dto) {
        viewVersionService.saveViewAsNewVersion(dto);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_VIEW_EDIT, name = "视图")
    @CacheRemove(tags = CacheKey.BIZ_VIEW_TAG + "," + CacheKey.BIZ_SCHEMA_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Transaction
    public void restoreViewVersion(@NotNull(message = "视图ID不能为空") Long viewId,
                                   @NotNull(message = "版本号不能为空") Integer version) {
        viewVersionService.restoreViewVersion(viewId, version);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_VIEW_EDIT, name = "视图")
    @CacheRemove(tags = CacheKey.BIZ_VIEW_TAG + "," + CacheKey.BIZ_SCHEMA_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Transaction
    public void deleteViewVersion(@NotNull(message = "视图ID不能为空") Long viewId,
                                  @NotNull(message = "版本号不能为空") Integer version) {
        viewVersionService.deleteViewVersion(viewId, version);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_VIEW_EDIT, name = "视图")
    @CacheRemove(tags = CacheKey.BIZ_VIEW_TAG + "," + CacheKey.BIZ_SCHEMA_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Transaction
    public void deleteView(@NotNull(message = "视图ID不能为空") Long viewId) {
        viewVersionService.deleteView(viewId);
    }

    @Override
    public VersionListDTO<SysBizViewVersionDTO> getViewVersions(@Validated @NotNull(message = "查询参数不能为空") BizViewVersionPageQuery query) {
        return viewVersionService.getViewVersions(query);
    }

    @Override
    @Cache(key = CacheKey.BIZ_SCRIPT + "${businessId}", seconds = 3600, tags = CacheKey.BIZ_SCRIPT_TAG)
    public List<SysBizScriptDTO> getScriptList(@NotNull(message = "业务ID不能为空") Long businessId) {
        return modelService.getScriptList(businessId);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_SCRIPT_EDIT, name = "脚本")
    @CacheRemove(tags = CacheKey.BIZ_SCRIPT_TAG)
    public void addOrUpdateScript(@Validated @NotNull(message = "请求参数不能为空") SysBizScriptDTO dto) {
        modelService.addOrUpdateScript(dto);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_SCRIPT_EDIT, name = "脚本")
    @CacheRemove(tags = CacheKey.BIZ_SCRIPT_TAG)
    public void deleteScript(@NotNull(message = "脚本ID不能为空") Long scriptId) {
        modelService.deleteScript(scriptId);
    }

    @Override
    @Cache(key = CacheKey.BIZ_WORKFLOW + "${businessId}", seconds = 3600, tags = CacheKey.BIZ_WORKFLOW_TAG)
    public List<SysBizWorkflowDTO> getWorkflowList(@NotNull(message = "业务ID不能为空") Long businessId) {
        return flowService.getWorkflowList(businessId);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_WORKFLOW_EDIT, name = "工作流")
    @CacheRemove(tags = CacheKey.BIZ_WORKFLOW_TAG)
    public void addOrUpdateWorkflow(@Validated @NotNull(message = "请求参数不能为空") SysBizWorkflowDTO dto) {
        flowService.addOrUpdateWorkflow(dto);
    }

    @Override
    public Map<String, Object> getWorkflowDetail(@NotNull(message = "工作流ID不能为空") Long workflowId) {
        return flowService.getWorkflowDetail(workflowId);
    }

    @Override
    public EasyPageResult<SysBizWorkflowVersionDTO> getWorkflowVersions(@Validated @NotNull(message = "查询参数不能为空") BizWorkflowVersionPageQuery query) {
        return flowService.getWorkflowVersions(query);
    }

    @Override
    @Cache(key = CacheKey.BIZ_WORKFLOW + "${workflowId}:version:${version}", seconds = 3600, tags = CacheKey.BIZ_WORKFLOW_TAG)
    public String getVersionDefinition(@NotNull(message = "工作流ID不能为空") Long workflowId,
                                       @NotNull(message = "版本号不能为空") Integer version) {
        return flowService.getVersionDefinition(workflowId, version);
    }

    @Override
    @Cache(key = CacheKey.BIZ_WORKFLOW + "${workflowId}:row", seconds = 3600, tags = CacheKey.BIZ_WORKFLOW_TAG)
    public SysBizWorkflowEntity getWorkflowById(@NotNull(message = "工作流ID不能为空") Long workflowId) {
        return flowService.getWorkflowById(workflowId);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_WORKFLOW_EDIT, name = "工作流")
    @CacheRemove(tags = CacheKey.BIZ_WORKFLOW_TAG)
    @Transaction
    public List<String> publishWorkflow(@NotNull(message = "工作流ID不能为空") Long workflowId,
                                        @NotBlank(message = "发布方式不能为空") String mode,
                                        String description) {
        return flowService.publishWorkflow(workflowId, mode, description);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_WORKFLOW_EDIT, name = "工作流")
    @CacheRemove(tags = CacheKey.BIZ_WORKFLOW_TAG)
    @Transaction
    public void rollbackWorkflow(@NotNull(message = "工作流ID不能为空") Long workflowId,
                                 @NotNull(message = "版本号不能为空") Integer version) {
        flowPublishService.rollbackWorkflow(workflowId, version);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_WORKFLOW_EDIT, name = "工作流")
    @CacheRemove(tags = CacheKey.BIZ_WORKFLOW_TAG)
    public void saveWorkflowVersion(@NotNull(message = "工作流ID不能为空") Long workflowId,
                                    @NotNull(message = "版本号不能为空") Integer version,
                                    String definition, String description) {
        flowPublishService.saveWorkflowVersion(workflowId, version, definition, description);
    }

    @Override
    @Lock(value = LockKey.BIZ_DESIGN_WORKFLOW_EDIT, name = "工作流")
    @CacheRemove(tags = CacheKey.BIZ_WORKFLOW_TAG)
    public void deleteWorkflow(@NotNull(message = "工作流ID不能为空") Long workflowId) {
        flowPublishService.deleteWorkflow(workflowId);
    }

    @Override
    public List<SysBizPrintTemplateDTO> getPrintTemplateList(Long businessId) {
        return printService.getPrintTemplateList(businessId);
    }

    @Override
    @Cache(key = CacheKey.BIZ_PRINT_TEMPLATE + "${templateId}", seconds = 3600, tags = CacheKey.BIZ_PRINT_TEMPLATE_TAG)
    public SysBizPrintTemplateDTO getPrintTemplate(Long templateId) {
        return printService.getPrintTemplate(templateId);
    }

    @Lock(value = LockKey.BIZ_DESIGN_PRINT_TEMPLATE_EDIT, name = "打印模板")
    @CacheRemove(tags = CacheKey.BIZ_PRINT_TEMPLATE_TAG)
    @Transaction
    public void addOrUpdatePrintTemplate(@Validated @NotNull(message = "请求参数不能为空") SysBizPrintTemplateDTO dto) {
        printService.addOrUpdatePrintTemplate(dto);
    }

    @Lock(value = LockKey.BIZ_DESIGN_PRINT_TEMPLATE_EDIT, name = "打印模板")
    @CacheRemove(tags = CacheKey.BIZ_PRINT_TEMPLATE_TAG)
    @Transaction
    public void deletePrintTemplate(@NotNull(message = "模板ID不能为空") Long templateId) {
        printService.deletePrintTemplate(templateId);
    }

    @Lock(value = LockKey.BIZ_DESIGN_PRINT_TEMPLATE_EDIT, name = "打印模板")
    @CacheRemove(tags = CacheKey.BIZ_PRINT_TEMPLATE_TAG)
    @Transaction
    public void savePrintTemplateAsNewVersion(@Validated @NotNull(message = "请求参数不能为空") SysBizPrintTemplateDTO dto) {
        printService.savePrintTemplateAsNewVersion(dto);
    }

    @Lock(value = LockKey.BIZ_DESIGN_PRINT_TEMPLATE_EDIT, name = "打印模板")
    @CacheRemove(tags = CacheKey.BIZ_PRINT_TEMPLATE_TAG)
    @Transaction
    public void restorePrintTemplateVersion(@NotNull(message = "模板ID不能为空") Long templateId,
                                            @NotNull(message = "版本号不能为空") Integer version) {
        printService.restorePrintTemplateVersion(templateId, version);
    }

    @Lock(value = LockKey.BIZ_DESIGN_PRINT_TEMPLATE_EDIT, name = "打印模板")
    @CacheRemove(tags = CacheKey.BIZ_PRINT_TEMPLATE_TAG)
    @Transaction
    public void deletePrintTemplateVersion(@NotNull(message = "模板ID不能为空") Long templateId,
                                           @NotNull(message = "版本号不能为空") Integer version) {
        printService.deletePrintTemplateVersion(templateId, version);
    }

    @Override
    public VersionListDTO<SysBizPrintTemplateVersionDTO> getPrintTemplateVersions(BizPrintTemplateVersionPageQuery query) {
        return printService.getPrintTemplateVersions(query);
    }

    @Override
    @Cache(key = CacheKey.BIZ_PRINT_TEMPLATE + "${businessId}:${code}:${version}", seconds = 3600, tags = CacheKey.BIZ_PRINT_TEMPLATE_TAG)
    public String getPrintTemplateByCode(Long businessId, String code, Integer version) {
        return printService.getPrintTemplateByCode(businessId, code, version);
    }

    @Lock(value = LockKey.BIZ_DESIGN_PRINT_TEMPLATE_EDIT, name = "打印模板")
    @CacheRemove(tags = CacheKey.BIZ_PRINT_TEMPLATE_TAG)
    public void bindPrintTemplate(@Validated @NotNull(message = "请求参数不能为空") SysBizPrintTemplateRefDTO dto) {
        printService.bindPrintTemplate(dto);
    }

    @Lock(value = LockKey.BIZ_DESIGN_PRINT_TEMPLATE_EDIT, name = "打印模板")
    @CacheRemove(tags = CacheKey.BIZ_PRINT_TEMPLATE_TAG)
    public void unbindPrintTemplate(@NotNull(message = "绑定关系ID不能为空") Long refId) {
        printService.unbindPrintTemplate(refId);
    }

    @Override
    public List<SysBizPrintTemplateRefDTO> getPrintTemplateRefs(Long templateId) {
        return printService.getPrintTemplateRefs(templateId);
    }

    @Override
    public List<SysBizPrintTemplateDTO> getBoundPrintTemplates(String refType, String refId) {
        return printService.getBoundPrintTemplates(refType, refId);
    }

    @Override
    public BizPrintRenderDataDTO renderPrintData(Long templateId, Long dataId) {
        return printService.renderPrintData(templateId, dataId);
    }
}
