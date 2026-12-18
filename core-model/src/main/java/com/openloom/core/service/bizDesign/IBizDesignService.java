package com.openloom.core.service.bizDesign;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.bizDesign.BizViewVersionPageQuery;
import com.openloom.core.domain.bizDesign.BizWorkflowVersionPageQuery;
import com.openloom.core.domain.bizDesign.DialectIndexCapabilityDTO;
import com.openloom.core.domain.bizDesign.DialectTextFieldLimitDTO;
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
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowVersionDTO;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateDTO;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateVersionDTO;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateRefDTO;
import com.openloom.core.domain.bizDesign.BizPrintTemplateVersionPageQuery;
import com.openloom.core.domain.bizDesign.BizPrintRenderDataDTO;
import com.openloom.core.domain.bizDesign.ViewConfig;
import com.openloom.core.domain.bizDesign.ViewRefRebuildResultDTO;
import com.openloom.core.domain.bizDesign.ViewSourceColumnDTO;
import com.openloom.core.domain.bizDesign.DataModelImportDTO;
import com.openloom.core.domain.bizDesign.ImportTableDTO;
import com.openloom.core.kernel.common.VersionListDTO;

import java.util.List;
import java.util.Map;

/**
 * 业务设计服务（数据模型 / 模型字段 / 视图 / 脚本 / 工作流）
 */
public interface IBizDesignService {
    /**
     * 查询业务下的数据模型列表
     *
     * @param businessId 业务ID
     * @return 数据模型列表
     */
    List<SysBizDataModelDTO> getDataModelList(Long businessId);

    /**
     * 全量查询数据模型列表（跨业务总览场景：轻量投影不含视图长文本字段；按业务ID、模型ID升序）
     *
     * @return 全量数据模型列表
     */
    List<SysBizDataModelListDTO> getAllDataModelList();

    /**
     * 新增或更新数据模型（新增时自动创建默认字段；更新时对新增的表类型自动补充字段）
     *
     * @param dto 数据模型
     */
    void addOrUpdateDataModel(SysBizDataModelDTO dto);

    /**
     * 预览视图配置生成的 SELECT（无状态：不落库、不执行 DDL、不校验视图名占用），
     * 供配置对话框保存前核对与「转为手写」时把生成文本填入手写框
     *
     * @param viewName   视图名（错误提示与方言校验用）
     * @param viewConfig 视图配置
     * @return 生成的 SELECT 语句
     * @throws com.openloom.common.exception.ArgumentException 配置不合法（列/分支/映射/常量有误）或方言不支持视图时抛出
     */
    String previewViewSql(String viewName, ViewConfig viewConfig);

    /**
     * 列出默认数据源中可导入的物理表（含系统平台表，导入后模型只读；已被数据模型绑定的表标记绑定模型名）
     *
     * @return 表清单，按表名忽略大小写排序
     */
    List<ImportTableDTO> listImportTables();

    /**
     * 从已有数据库表导入数据模型：只登记模型与字段元数据，不执行任何 DDL；
     * 导入后同步状态为未同步，需管理员点击「同步到数据库」补齐缺失的平台必需列
     *
     * @param dto 导入请求
     * @return 新建的数据模型ID
     */
    Long importDataModelFromTable(DataModelImportDTO dto);

    /**
     * 从表结构刷新模型字段配置：以物理表当前列为唯一真源删除并重建字段行，
     * 刷新后字段配置与物理表一致（仅限导入自系统平台表的只读模型调用）
     *
     * @param modelId 模型ID
     */
    void refreshModelFromTable(Long modelId);

    /**
     * 删除数据模型（级联删除其下所有字段）
     *
     * @param modelId   模型ID
     * @param dropTable 是否同步删除物理表
     */
    void deleteDataModel(Long modelId, Boolean dropTable);

    /**
     * 查询模型下的字段列表（不分页，按sort升序）
     *
     * @param modelId 模型ID
     * @return 字段列表
     */
    List<SysBizDataModelFieldDTO> getModelFieldList(Long modelId);

    /**
     * 查询模型下的字段列表（表单场景版，按sort升序；末尾追加流程标题虚拟内置字段）
     *
     * @param modelId 模型ID
     * @return 字段列表（含虚拟流程标题字段）
     */
    List<SysBizDataModelFieldDTO> getModelFieldListForForm(Long modelId);

    /**
     * 查询模型可用的引用属性字段（合成键 `引用字段fieldKey$目标字段fieldKey`，供导出列候选展示）
     *
     * @param modelId 模型ID
     * @return 引用属性字段列表；无 OBJECT 引用字段时返回空列表
     */
    List<SysBizDataModelFieldDTO> getRefAttrFields(Long modelId);

    /**
     * 新增或更新模型字段（基础内置字段不可编辑）
     *
     * @param dto 模型字段
     */
    void addOrUpdateModelField(SysBizDataModelFieldDTO dto);

    /**
     * 删除模型字段（基础内置字段及已勾选表类型字段不可删除）
     *
     * @param fieldId 字段ID
     */
    void deleteModelField(Long fieldId);

    /**
     * 查询模型对应的物理列清单（内置列 + 模型字段列），供索引配置选择列
     *
    * @param modelId 模型ID
    * @return 物理列清单，含展示名与是否可建索引
    */
    List<ModelColumnDTO> getModelColumns(Long modelId);

    /**
     * 查询物理表的列清单，供数据库视图配置的分支列映射与过滤条件选择源列
     *
     * @param tableName 物理表名
     * @return 列清单（列名/展示名/平台业务类型/长度/小数位），按表中定义顺序
     */
    List<ViewSourceColumnDTO> listTableColumns(String tableName);

    /**
     * 当前默认数据源的索引能力（方言名、是否支持索引、键长上限、上限是否被数据库强制校验、每字符估算字节数）
     * <p>取自方言能力表，不访问数据库。索引可行性全部由后端判定，本方法只让管理员看见判定依据；
     * 数据库类型无法识别时 {@code dialect} 为 null，其余字段描述回落的通用规则</p>
     *
     * @return 索引能力
     */
    DialectIndexCapabilityDTO getIndexCapability();

    /**
     * 当前默认数据源的文本字段长度上限（供设计器动态限制长度输入）
     *
     * @return 上限描述；无法识别数据源时上限为空、不限制
     */
    DialectTextFieldLimitDTO getTextFieldLimit();

    /**
     * 保存模型的索引定义（只保存元数据，需再执行「同步到数据库」才会落到物理表）
     *
     * @param modelId 模型ID
     * @param indexes 索引定义全集，为空表示清空索引配置
     */
    void saveModelIndexes(Long modelId, List<ModelIndex> indexes);

    /**
     * 同步模型定义到数据库：表不存在则建表并自动创建配置的索引；
     * 表已存在则只增补缺失列，索引不自动变更，改为返回比对结论与待执行 SQL 交管理员评估
     *
     * @param modelId 模型ID
     * @return 同步结果
     */
    ModelSyncResultDTO syncDataModelTable(Long modelId);

    /**
     * 查询模型的物理表同步状态（模型列表标记「未同步」用；模型列表本身有缓存，状态必须实时查）
     *
     * @param modelIds 模型ID清单
     * @return 同步状态清单
     */
    List<ModelSyncStateDTO> getModelSyncState(List<Long> modelIds);

    /**
     * 查询模型定义与数据库实际表/视图结构的差异（只读：不执行 DDL，也不修改字段配置）
     * <p>列差异与模型列表红点同源判定；索引与视图差异均给出结构化明细与待执行 SQL</p>
     *
     * @param modelId 模型ID
     * @return 结构差异；外部只读模型返回 applicable=false
     */
    ModelStructureDiffDTO getModelStructureDiff(Long modelId);

    /**
     * 查询数据模型（或其某个字段）被哪些模块/业务下的哪些视图与工作流引用
     * <p>供管理员改动表结构、字段名前评估影响面。视图侧走 {@code sys_biz_view_ref} 反向表按信号反查命中的视图，
     * 再回表载入这些视图（投影掉 schema/overrides）；工作流侧实时扫描定义 JSON，不落反向表。</p>
     * <p><b>边界</b>：工作流只扫与模型同业务的流程——跨业务的流程即便在条件里写了同名字段也不会出现在结果中，
     * 评估跨业务改名影响时不能只看本接口。视图侧的「字段名匹配」与工作流侧除「节点绑定字段」外的各类结论
     * 都是按名字匹配，可能是同名的其他表字段，需人工复核（refType 文案里已标明）。</p>
     *
     * @param modelId  模型ID
     * @param fieldKey 数据库字段名；为空表示查询整张表的引用，非空表示查询该字段的引用
     * @return 引用了目标的视图与工作流清单，用 {@code refKind} 区分（view / workflow）
     */
    List<ModelRefViewDTO> getModelReferences(Long modelId, String fieldKey);

    /**
     * 全量重建视图引用反向表（管理员手动触发；启动时也会自动补齐一次）
     *
     * @param compare 是否顺带跑一次新旧口径等价性比对：true 时用旧的全量扫描实现逐个模型/字段复算一遍引用结论，
     *                把差异写进返回值的 diffs。这是验证反向表没有漏报的唯一手段（漏报的后果是管理员误删字段），
     *                但要把所有视图的 longtext 载入堆，视图多时很慢，只在校验期开
     * @return 重建结果（视图数、信号行数、耗时、失败清单、比对差异）
     */
    ViewRefRebuildResultDTO rebuildViewRefs(boolean compare);

    /**
     * 全量重建工作流引用反向表（管理员手动触发；启动时也会自动补齐一次）
     * <p>单个工作流重建失败不中断整体，结论看应用日志：无等价性比对（比对基准只在视图侧保留），
     * 正确性靠所有工作流写入点以重建收尾的不变式保证。</p>
     */
    void rebuildWorkflowRefs();

    /**
     * 查询业务下的视图列表（不分页）
     *
     * @param businessId 业务ID
     * @return 视图列表
     */
    List<SysBizViewDTO> getViewList(Long businessId);

    /**
     * 查询业务下指定平台的基础视图列表（platform：pc / mobile / all）
     *
     * @param businessId 业务ID
     * @param platform   平台
     * @return 基础视图列表
     */
    List<SysBizViewDTO> getBaseViewList(Long businessId, String platform);

    /**
     * 查询某个基础视图下的派生视图列表（不分页）
     *
     * @param businessId 业务ID
     * @param baseViewId 基础视图ID
     * @return 派生视图列表
     */
    List<SysBizViewDTO> getDerivedViewList(Long businessId, Long baseViewId);

    /**
     * 新增或更新视图（视图类型不可变更：更新时以库中类型覆盖请求值）
     *
     * @param dto 视图
     */
    void addOrUpdateView(SysBizViewDTO dto);

    /**
     * 获取视图的合并后Schema（基础视图返回自身schema；普通视图返回基础schema+overrides合并结果）
     *
     * @param viewId 视图ID
     * @return 合并后的页面结构
     */
    Map<String, Object> getViewSchema(Long viewId);

    /**
     * 查询业务下的脚本列表（不分页）
     *
     * @param businessId 业务ID
     * @return 脚本列表
     */
    List<SysBizScriptDTO> getScriptList(Long businessId);

    /**
     * 新增或更新脚本（触发事件仅允许beforeSubmit/afterSave）
     *
     * @param dto 脚本
     */
    void addOrUpdateScript(SysBizScriptDTO dto);

    /**
     * 删除脚本
     *
     * @param scriptId 脚本ID
     */
    void deleteScript(Long scriptId);

    /**
     * 查询业务下的工作流列表（不分页）
     *
     * @param businessId 业务ID
     * @return 工作流列表
     */
    List<SysBizWorkflowDTO> getWorkflowList(Long businessId);

    /**
     * 新增或更新工作流（保存=仅存草稿，不产生版本；新建草稿版本号为0）
     *
     * @param dto 工作流
     */
    void addOrUpdateWorkflow(SysBizWorkflowDTO dto);

    /**
     * 删除工作流
     *
     * @param workflowId 工作流ID
     */
    void deleteWorkflow(Long workflowId);

    /**
     * 查询工作流详情（草稿内容 + 当前生效版本定义 + 是否有未发布修改）
     *
     * @param workflowId 工作流ID
     * @return {workflow, effectiveDefinition, hasUnpublishedChanges}
     */
    Map<String, Object> getWorkflowDetail(Long workflowId);

    /**
     * 分页查询工作流历史版本清单（版本号倒序）
     *
     * @param query 分页查询参数（工作流ID + 页码/每页行数）
     * @return 版本分页结果（含创建时间）
     */
    EasyPageResult<SysBizWorkflowVersionDTO> getWorkflowVersions(BizWorkflowVersionPageQuery query);

    /**
     * 查询指定版本行的流程定义原文（供流程引擎实时读取实例引用版本；带缓存，版本行写入时随 BIZ_WORKFLOW_TAG 失效）
     *
     * @param workflowId 工作流ID
     * @param version    版本号
     * @return 版本定义JSON原文；版本行不存在返回null
     */
    String getVersionDefinition(Long workflowId, Integer version);

    /**
     * 查询工作流实体行（引擎侧按ID实时读取；带缓存，行写入时随 BIZ_WORKFLOW_TAG 失效）
     *
     * @param workflowId 工作流ID
     * @return 工作流实体行；不存在返回null
     */
    SysBizWorkflowEntity getWorkflowById(Long workflowId);

    /**
     * 发布工作流：RELEASE全新发布（版本号+1，草稿快照为新版本，不影响在途）；
     * RELEASE_EDIT修改发布（覆盖当前生效版本内容，版本号不变，影响在途）
     *
     * @param workflowId  工作流ID
     * @param mode        RELEASE / RELEASE_EDIT
     * @param description 版本说明
     * @return 配置期警告（人工节点字段权限相关），只提示不阻断发布，无则空列表
     */
    List<String> publishWorkflow(Long workflowId, String mode, String description);

    /**
     * 回退当前生效版本到指定历史版本（仅改变生效版本号，草稿内容保留）
     *
     * @param workflowId 工作流ID
     * @param version    目标版本号
     */
    void rollbackWorkflow(Long workflowId, Integer version);

    /**
     * 编辑并更新指定历史版本的定义（覆盖版本表记录，不影响草稿与其他版本）
     *
     * @param workflowId  工作流ID
     * @param version     版本号
     * @param definition  新的流程定义
     * @param description 版本说明
     */
    void saveWorkflowVersion(Long workflowId, Integer version, String definition, String description);

    /**
     * 保存视图为新版本：本次提交内容写入新版本行，主表切到新版本并置为当前生效
     * <p>当前生效版本在版本表缺行时先按主表当前内容补建快照；已有版本行绝不改写。</p>
     *
     * @param dto 视图（含新内容与可选版本说明）
     */
    void saveViewAsNewVersion(SysBizViewDTO dto);

    /**
     * 恢复视图历史版本：把版本行内容写回主表并切为当前生效版本（不新增版本号）
     *
     * @param viewId  视图ID
     * @param version 目标版本号
     */
    void restoreViewVersion(Long viewId, Integer version);

    /**
     * 删除视图非当前生效版本（被流程/页面/视图引用时阻止并列出引用方）
     *
     * @param viewId  视图ID
     * @param version 版本号
     */
    void deleteViewVersion(Long viewId, Integer version);

    /**
     * 删除业务视图（含全部版本行）：被派生视图/工作流/打印模板/动态页面/其他视图引用时阻止并列出引用方
     *
     * @param viewId 视图ID
     */
    void deleteView(Long viewId);

    /**
     * 分页查询视图历史版本清单（版本号倒序）
     *
     * @param query 分页查询参数（视图ID + 页码/每页行数）
     * @return 版本列表（含当前生效/最新版本号与分页信息）
     */
    VersionListDTO<SysBizViewVersionDTO> getViewVersions(BizViewVersionPageQuery query);

    /**
     * 按视图编码+版本号获取合并后Schema（version为空或0时取最新版本；历史版本取版本表快照）
     *
     * @param businessId 业务ID
     * @param code       视图编码
     * @param version    版本号（可选，空/0=最新）
     * @return 合并后的页面结构
     */
    Map<String, Object> getViewSchemaByCode(Long businessId, String code, Integer version);

    // ==================== 打印模板 ====================

    /**
     * 查询业务下的打印模板列表（不分页）
     *
     * @param businessId 业务ID（可空，空时查全部独立模板）
     * @return 打印模板列表
     */
    List<SysBizPrintTemplateDTO> getPrintTemplateList(Long businessId);

    /**
     * 获取打印模板详情
     *
     * @param templateId 模板ID
     * @return 模板详情
     */
    SysBizPrintTemplateDTO getPrintTemplate(Long templateId);

    /**
     * 新增或更新打印模板
     *
     * @param dto 打印模板
     */
    void addOrUpdatePrintTemplate(SysBizPrintTemplateDTO dto);

    /**
     * 删除打印模板（被绑定时阻止）
     *
     * @param templateId 模板ID
     */
    void deletePrintTemplate(Long templateId);

    /**
     * 保存打印模板为新版本
     *
     * @param dto 打印模板（含新内容与可选版本说明）
     */
    void savePrintTemplateAsNewVersion(SysBizPrintTemplateDTO dto);

    /**
     * 恢复打印模板历史版本
     *
     * @param templateId 模板ID
     * @param version    目标版本号
     */
    void restorePrintTemplateVersion(Long templateId, Integer version);

    /**
     * 删除打印模板非当前生效版本
     *
     * @param templateId 模板ID
     * @param version    版本号
     */
    void deletePrintTemplateVersion(Long templateId, Integer version);

    /**
     * 分页查询打印模板历史版本清单
     *
     * @param query 分页查询参数
     * @return 版本列表
     */
    VersionListDTO<SysBizPrintTemplateVersionDTO> getPrintTemplateVersions(BizPrintTemplateVersionPageQuery query);

    /**
     * 按模板编码+版本号获取模板内容
     *
     * @param businessId 业务ID
     * @param code       模板编码
     * @param version    版本号（可选，空/0=最新）
     * @return 模板内容JSON
     */
    String getPrintTemplateByCode(Long businessId, String code, Integer version);

    /**
     * 绑定打印模板到场景
     *
     * @param dto 绑定关系
     */
    void bindPrintTemplate(SysBizPrintTemplateRefDTO dto);

    /**
     * 解绑打印模板
     *
     * @param refId 绑定关系ID
     */
    void unbindPrintTemplate(Long refId);

    /**
     * 查询打印模板的全部绑定关系
     *
     * @param templateId 打印模板ID
     * @return 绑定关系列表
     */
    List<SysBizPrintTemplateRefDTO> getPrintTemplateRefs(Long templateId);

    /**
     * 查询场景绑定的打印模板列表
     *
     * @param refType 绑定类型
     * @param refId   绑定目标ID
     * @return 模板列表
     */
    List<SysBizPrintTemplateDTO> getBoundPrintTemplates(String refType, String refId);

    /**
     * 组装打印渲染数据
     * <p>按模板关联的数据模型读取业务数据（主表行 + 以子模型 code 为键嵌入的子表明细），
     * 连同模板内容与纸张配置一并返回，供前端渲染预览与打印。</p>
     *
     * @param templateId 打印模板ID
     * @param dataId     业务数据ID
     * @return 渲染数据
     */
    BizPrintRenderDataDTO renderPrintData(Long templateId, Long dataId);
}
