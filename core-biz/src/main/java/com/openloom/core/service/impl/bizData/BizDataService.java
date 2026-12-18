package com.openloom.core.service.impl.bizData;

import com.easy.query.core.api.client.EasyQueryClient;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.basic.api.flat.MapQueryable;
import com.easy.query.core.basic.jdbc.executor.internal.enumerable.JdbcStreamResult;
import com.easy.query.core.common.MapValue;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.*;
import com.openloom.common.utils.*;
import com.openloom.core.domain.bizData.*;
import com.openloom.core.domain.bizData.proxy.SysBizDataTemplateEntityProxy;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.flow.*;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.*;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.file.IFileCleanupService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.bizDesign.ContentSanitizer;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranListener;
import org.noear.solon.data.tran.TranUtils;
import org.noear.solon.validation.annotation.Valid;
import tools.jackson.core.type.TypeReference;

import java.sql.Clob;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.FIELD_KEY_PATTERN;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import static com.openloom.core.service.impl.schema.DynamicTableFacade.columnName;
import com.openloom.core.service.impl.auth.AuthSupport;
import org.noear.solon.annotation.Inject;

/**
 * 通用业务数据运行时实现
 * 动态表物理结构 = id（恒建主键）+ 内置列（审计六列/deleted/version/sort_no，跟随字段行存在与否建列）+ 模型字段，
 * 逻辑删除与租户过滤同样按字段行存在性条件化（见 {@link #builtinColumnsOf}）；
 * 写入走 map 族 API（key=数据库列名，值参数绑定），不依赖实体元数据；
 * map 族 API 不做命名转换，内置审计列物理名统一按 Entity 属性常量经数据源 NameConversion 现场推导
 */
@Component
@Valid
@Slf4j
public class BizDataService extends BaseService<SysBizDataTemplateEntity, SysBizDataTemplateEntityProxy> implements IBizDataService, TableSyncProvider {

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysBizFlowRelEntity.class, SysBizBatchRuleEntity.class, SysBizDataPendingEntity.class, SysBizDataDeleteEntity.class, SysBizFlowDraftEntity.class, SysBizBillNoSeqEntity.class, SysBizDataModelFieldEntity.class, SysBizDataDraftEntity.class};

    @Inject
    private BizDataDraftSubmitService draftSubmitService;

    @Inject
    private BizDataFormInitService formInitService;

    @Inject
    private BizDataInstanceEditService instanceEditService;

    @Inject
    private BizDataMappingService mappingService;

    @Inject
    private BizDataPendingService pendingService;

    @Inject
    private BizDataQueryService queryService;

    @Inject
    private BizTableStructureService tableStructureService;

    @Inject
    private BizDataSubTableService subTableService;

    @Inject
    private BizDataWriteService writeService;

    @Inject
    private ICacheService cacheService;

    /**
     * 新增提交幂等结果缓存时长（秒）：覆盖用户重试与客户端自动重发的窗口即可
     */
    private static final int SAVE_IDEM_TTL_SECONDS = 300;

    @Override
    public Class<?>[] syncTables() {
        return tableStructureService.syncTables();
    }

    @Override
    public ModelSyncResultDTO syncTable(Long modelId) {
        return tableStructureService.syncTable(modelId);
    }

    @Override
    public List<ModelColumnDTO> getModelColumns(Long modelId) {
        return tableStructureService.getModelColumns(modelId);
    }

    @Override
    public List<DynamicColumn> modelTableColumns(Long modelId) {
        return tableStructureService.modelTableColumns(modelId);
    }

    @Override
    public List<DynamicIndex> modelTableIndexes(Long modelId) {
        return tableStructureService.modelTableIndexes(modelId);
    }

    @Override
    public boolean physicalTableExists(String tableName) {
        return tableStructureService.physicalTableExists(tableName);
    }

    @Override
    public boolean isModelTableOutdated(Long modelId) {
        return tableStructureService.isModelTableOutdated(modelId);
    }

    @Override
    public ModelStructureDiffDTO structureDiff(Long modelId) {
        return tableStructureService.structureDiff(modelId);
    }

    @Override
    public EasyPageResult<Map<String, Object>> page(BizDataPageQuery query) {
        return queryService.page(query);
    }

    @Override
    public void streamRows(BizDataPageQuery query, int fetchSize, int chunkSize,
                           Consumer<List<Map<String, Object>>> sink) {
        queryService.streamRows(query, fetchSize, chunkSize, sink);
    }

    /**
         * 结果行后处理管线：Clob 归一化 → 加密列解密 → 数组列反序列化 → 人名回填 → 流程列回填 → 对象引用回填。
         * <p>模型直查与查询脚本结果共用同一条管线，保证脚本取数与模型直查的输出逐字段同口径；
         * 顺序不可调换（人名/流程列依赖解密后的值，引用回填在原行上追加合成键）。</p>
         *
         * @param modelId 数据模型ID
         * @param rows    数据行列表（原地处理，可为空集合）
         */
    @Override
    public void applyRowPipeline(Long modelId, List<Map<String, Object>> rows) {
        queryService.applyRowPipeline(modelId, rows);
    }

    @Override
    public List<Map<String, Object>> readRows(Long modelId, List<BizDataFilter> filters, List<BizDataOrder> orders,
                                              Integer offset, Integer limit) {
        return queryService.readRows(modelId, filters, orders, offset, limit);
    }

    @Override
    public void updateCalcValues(Long modelId, Long recordId, Map<String, Object> values) {
        queryService.updateCalcValues(modelId, recordId, values);
    }

    /**
         * 关键字模糊取数（选择器 MODEL 方式的读通道）：对指定字段做 OR-LIKE，
         * 自动追加逻辑删除与租户/公司隔离过滤；字段经模型白名单校验，AES 加密列拒绝（密文不可子串匹配），
         * Token 加密列按密文 pattern 匹配（与筛选算子同口径）
         *
         * @param modelId       数据模型ID
         * @param keywordFields 关键字搜索字段（模型字段键，不可为空）
         * @param keyword       关键字（原样参与 LIKE，调用方负责非空判定）
         * @param offset        偏移量（null或负数按0）
         * @param limit         最大行数（null或非正数按全局硬上限）
         * @return 数据行列表（Clob已归一化、加密列已解密、数组列已反序列化；不含人名/流程列/引用回填）
         */
    @Override
    public List<Map<String, Object>> keywordRows(Long modelId, List<String> keywordFields, String keyword,
                                                 Integer offset, Integer limit) {
        return queryService.keywordRows(modelId, keywordFields, keyword, offset, limit);
    }

    /**
         * 关键字模糊计数（与 {@link #keywordRows} 同口径，选择器分页总数用）
         *
         * @param modelId       数据模型ID
         * @param keywordFields 关键字搜索字段（模型字段键，不可为空）
         * @param keyword       关键字
         * @return 命中行数
         */
    @Override
    public long keywordCount(Long modelId, List<String> keywordFields, String keyword) {
        return queryService.keywordCount(modelId, keywordFields, keyword);
    }

    /**
         * 父级取值存在性批量判定（选择器逐级加载的 hasChildren）：库内一次去重查询
         * <p>取值按列绑定类型转换后等值比对，自动追加逻辑删除与租户/公司隔离过滤；
         * AES 加密列不可比对（密文不支持等值搜索），Token 列按密文匹配、取出后解密。
         * 外部数据源回落通用取数门面扫描。</p>
         *
         * @param modelId     数据模型ID
         * @param parentField 父级字段键
         * @param values      待判定的父级取值集合（内部按 500 分批）
         * @return 已作为父级出现过的取值文本集合
         */
    @Override
    public Set<String> existingParentValues(Long modelId, String parentField, Collection<?> values) {
        return queryService.existingParentValues(modelId, parentField, values);
    }

    @Override
    public long countRows(Long modelId, List<BizDataFilter> filters) {
        return queryService.countRows(modelId, filters);
    }

    /**
         * 查询指定字段库内去重值（distinct 非空值，供业务列表查询下拉选项）
         * 自动追加逻辑删除与租户/公司隔离过滤；返回值上限 {@link #SEARCH_OPTIONS_MAX} 条
         *
         * @param modelId 数据模型ID
         * @param field   字段列名（经模型字段+内置列白名单校验）
         * @return 去重去空后的字符串值列表
         */
    @Override
    public List<String> searchOptions(Long modelId, String field) {
        return queryService.searchOptions(modelId, field);
    }

    @Override
    public Map<String, Object> getDetail(Long modelId, Long id) {
        return queryService.getDetail(modelId, id);
    }

    @Override
    public Map<String, Object> readDataRow(Long modelId, Long dataId) {
        return queryService.readDataRow(modelId, dataId);
    }

    @Override
    public LocalDateTime readDataCreateTime(Long modelId, Long dataId) {
        return queryService.readDataCreateTime(modelId, dataId);
    }

    @Override
    public Map<Long, String> billNoMap(Long modelId, List<Long> dataIds) {
        return queryService.billNoMap(modelId, dataIds);
    }

    @Override
    public Long updateDataRow(Long modelId, Long dataId, Map<String, Object> data, Long expectedVersion, Long instanceId,
                              List<Long> removedFileIds) {
        return writeService.updateDataRow(modelId, dataId, data, expectedVersion, instanceId, removedFileIds);
    }

    @Override
    public BizInstanceFormData readInstanceFormData(Long modelId, Long dataId, Long instanceId) {
        return instanceEditService.readInstanceFormData(modelId, dataId, instanceId);
    }

    @Override
    public boolean hasPendingEdit(Long instanceId) {
        return instanceEditService.hasPendingEdit(instanceId);
    }

    @Override
    public Long writeInstanceFormData(Long modelId, Long dataId, Long instanceId, Map<String, Object> data, Long version,
                                      List<Long> removedFileIds) {
        return instanceEditService.writeInstanceFormData(modelId, dataId, instanceId, data, version, removedFileIds);
    }

    @Override
    public void applyInstanceFormData(Long instanceId) {
        instanceEditService.applyInstanceFormData(instanceId);
    }

    @Override
    public void invalidateInstanceFormData(Long instanceId) {
        instanceEditService.invalidateInstanceFormData(instanceId);
    }

    @Override
    public CancelChannel resolveCancelChannel(Long instanceId) {
        return instanceEditService.resolveCancelChannel(instanceId);
    }

    @Override
    public void discardInstanceFormData(Long instanceId) {
        instanceEditService.discardInstanceFormData(instanceId);
    }

    @Override
    public boolean isDeleteFlow(Long instanceId) {
        return instanceEditService.isDeleteFlow(instanceId);
    }

    @Override
    public boolean applyDeleteFlow(Long instanceId) {
        return instanceEditService.applyDeleteFlow(instanceId);
    }

    @Override
    public void deleteDataRow(Long modelId, Long dataId) {
        writeService.deleteDataRow(modelId, dataId);
    }

    /**
         * 解析暂存行的待清理附件 JSON
         *
         * @param json 暂存removedFileIds列JSON文本
         * @return 附件ID列表；内容为空或损坏时返回空列表
         */
    public static List<Long> parseRemovedFileIds(String json) {

        if (StringUtils.isEmpty(json)) {
            return new ArrayList<>();
        }
        //显式声明 List<?>（不能用 var：deserialize 的 T 无目标类型会推断为 Object）
        List<?> parsed = JsonUtils.deserialize(json, List.class);
        var ids = new ArrayList<Long>();
        if (parsed == null) {
            return ids;
        }
        for (var item : parsed) {
            if (item instanceof Number number) {
                ids.add(number.longValue());
            } else if (item != null) {
                try {
                    ids.add(Long.valueOf(String.valueOf(item)));
                } catch (NumberFormatException ignored) {
                    //非数字项忽略
                }
            }
        }
        return ids;
    
    }

    /**
         * 附件ID去空去重（保持提交顺序）
         *
         * @param fileIds 原始附件ID列表（可空）
         * @return 去空去重后的列表
         */
    public static List<Long> distinctFileIds(List<Long> fileIds) {

        if (ListUtils.isEmpty(fileIds)) {
            return new ArrayList<>();
        }
        var ids = new LinkedHashSet<Long>();
        for (var fileId : fileIds) {
            if (fileId != null) {
                ids.add(fileId);
            }
        }
        return new ArrayList<>(ids);
    
    }

    /**
         * 把本次附件清单并入累计清单
         *
         * @param target 累计清单（就地修改）
         * @param source 本次清单（可空）
         * @return true=累计清单有新增项
         */
    public static boolean addAllDistinct(List<Long> target, List<Long> source) {

        if (ListUtils.isEmpty(source)) {
            return false;
        }
        var changed = false;
        for (var fileId : source) {
            if (fileId != null && !target.contains(fileId)) {
                target.add(fileId);
                changed = true;
            }
        }
        return changed;
    
    }

    /**
         * 流程编辑提交（对已有数据发起编辑流程，由 flowEdit 权限位放行）：审批通过后生效——
         * 提交只创建暂存行（业务行零写入、零变更日志、零版本推进），实例到达 APPROVED 时由
         * {@link #applyInstanceFormData} 把载荷写回业务行；拒绝/作废/强制结束/异常终止一律不生效。
         * <p>提交时以只读口径解析生效期 CAS 基准 baseVersion（与 {@link #updateDataRow} 的不相交自动
         * 合并判定同源，无写副作用）；活跃实例互斥口径与直改一致：存在办理中/已退回待重提交实例时拒绝。</p>
         *
         * @param dto 提交流（modelId/dataId/workflowId/data/version）
         * @return 保存结果（数据ID/流程关联记录ID/流程实例ID）
         * @throws NotAllowedException 数据行存在活跃流程实例（办理中/已退回待重提交）时抛出
         */
    @Override
    @Lock(value = LockKey.BIZ_DATA_EDIT + "${dto.modelId}:${dto.dataId}", name = "业务数据")
    @Transaction
    public BizDataSaveResult editSubmit(BizDataEditSubmitDTO dto) {
        return writeService.editSubmit(dto);
    }

    @Override
    @Lock(value = LockKey.BIZ_DATA_EDIT + "${dto.modelId}:${dto.dataId}", name = "业务数据")
    @Transaction
    public BizDataSaveResult deleteSubmit(BizDataDeleteSubmitDTO dto) {
        return writeService.deleteSubmit(dto);
    }

    /**
         * 查询数据模型所属业务ID（动态权限码校验用）
         *
         * @param modelId 数据模型ID
         * @return 业务ID
         */
    @Override
    public Long getBusinessIdByModel(Long modelId) {
        return writeService.getBusinessIdByModel(modelId);
    }

    @Override
    @Lock(value = LockKey.BIZ_DATA_EDIT + "${dto.modelId}", name = "业务数据")
    @Transaction
    public BizDataSaveResult save(BizDataSaveDTO dto) {
        //无 requestId 视为不支持幂等的调用方，按原逻辑直接保存
        if (StringUtils.isEmpty(dto.getRequestId())) {
            return writeService.save(dto);
        }
        String idemKey = CacheKey.BIZ_DATA_SAVE_IDEM + AuthSupport.getLoginId() + ":" + dto.getRequestId();
        BizDataSaveResult cached = cacheService.get(idemKey, BizDataSaveResult.class);
        if (cached != null) {
            return cached;
        }
        BizDataSaveResult result = writeService.save(dto);
        //事务提交后才落缓存：回滚时不留下"成功"结果，否则重试会拿到未真正保存的数据
        afterCommit(() -> cacheService.store(idemKey, result, SAVE_IDEM_TTL_SECONDS));
        return result;
    }

    /**
     * 在事务提交后执行（回滚不触发；不在事务中则立即执行），失败只记日志
     */
    private void afterCommit(Runnable action) {
        if (TranUtils.inTrans()) {
            TranUtils.listen(new TranListener() {
                @Override
                public void afterCommit() {
                    runQuietly(action);
                }
            });
        } else {
            runQuietly(action);
        }
    }

    private void runQuietly(Runnable action) {
        try {
            action.run();
        } catch (Throwable e) {
            log.error("[业务数据] 提交后动作执行失败", e);
        }
    }

    @Override
    @Transaction
    public BizDataSaveResult saveDraft(BizDataSaveDraftDTO dto) {
        return draftSubmitService.saveDraft(dto);
    }

    @Override
    @Transaction
    public void commitDraftData(Long instanceId) {
        draftSubmitService.commitDraftData(instanceId);
    }

    /**
         * 按流程标题规则片段拼接标题：text 取 content / date 按 format 取当前日期 / moduleName 取模块名 / businessName 取业务名 / submitter 取提交人姓名；
         * 上下文值缺失的片段跳过，段间直接相连（分隔符由用户拖固定文本片段表达）
         *
         * @param rules         流程标题规则片段（工作流配置，非空）
         * @param moduleName    模块名，可为空
         * @param businessName  业务名，可为空
         * @param submitterName 提交人姓名，可为空
         * @return 拼接后的标题（全部片段均无值时为空串）
         */
    public static String joinFlowTitleRule(List<FlowTitleRule> rules, String moduleName, String businessName, String submitterName) {

        var title = new StringBuilder();
        for (var rule : rules) {
            if (rule == null || rule.getType() == null) {
                continue;
            }
            switch (rule.getType()) {
                case "text" -> title.append(rule.getContent() == null ? "" : rule.getContent());
                case "date" -> title.append(BizDataBillSupport.formatDateSegment(rule.getFormat(), "流程标题规则"));
                case "moduleName" -> title.append(moduleName == null ? "" : moduleName);
                case "businessName" -> title.append(businessName == null ? "" : businessName);
                case "submitter" -> title.append(submitterName == null ? "" : submitterName);
                default -> throw new ArgumentException("流程标题规则类型不合法[" + rule.getType() + "]");
            }
        }
        return title.toString();
    
    }

    @Override
    public List<String> getSubModelKeys(Long mainModelId) {
        return subTableService.getSubModelKeys(mainModelId);
    }

    @Override
    public Long mainModelIdOf(Long businessId) {
        return subTableService.mainModelIdOf(businessId);
    }

    /**
         * 系统代创建子流程业务数据：子流程数据独立，仅在触发时点按输入映射从父数据取值落库。
         * <p>不跑业务脚本、不走字段权限（系统代创建属平台旁路）；单据号/审计/版本/租户列按 save 管线
         * 同一口径写入，审计创建人取子实例发起人而非登录态（系统线程触发时无登录上下文）。</p>
         *
         * @param dto 创建参数（子模型/工作流/标题/发起人/父侧定位/输入映射）
         * @return 保存结果（数据ID/单据号/流程关联记录ID）
         */
    @Override
    @Lock(value = LockKey.BIZ_DATA_EDIT + "${dto.childModelId}", name = "业务数据")
    @Transaction
    public BizDataSaveResult createChildData(BizChildDataCreateDTO dto) {
        return subTableService.createChildData(dto);
    }

    /**
         * 批量拆分：来源数据的子表明细行逐行拆为目标模型主数据（来源流程审批通过后的系统代创建）。
         * <p>单据号/审计/版本/租户列按系统口径写入（审计创建人取来源实例发起人，系统线程触发时无登录上下文），
         * 不跑业务脚本、不走字段权限；每行同事务落流程关联记录（instanceId=来源实例、state=来源实例终态值），
         * 供列表流程状态回填与来源溯源。同一实例对同一目标模型重复触发时按关联记录判定幂等跳过。</p>
         *
         * @param rule       拆分规则（来源模型/来源子表code/目标模型/字段映射JSON）
         * @param srcDataId  来源业务数据ID（申请单主数据）
         * @param instanceId 来源流程实例ID（关联记录回填与幂等判定用）
         * @return 新建目标数据ID列表；已拆分过或来源子表无行时返回空列表
         */
    @Override
    @Transaction
    public List<Long> splitBatchData(SysBizBatchRuleEntity rule, Long srcDataId, Long instanceId) {
        return subTableService.splitBatchData(rule, srcDataId, instanceId);
    }

    /**
         * 子流程数据输入重同步（父再次推进到子流程节点：按输入映射覆盖既有子数据的映射列，
         * 子表行以父行数为准增/减）；目标数据版本冲突时抛出，由触发链路翻译为触发失败回退
         *
         * @param dto 同步参数（目标=子数据 / 源=父数据 / 映射=inputMapping）
         */
    @Override
    @Transaction
    public void resyncChildData(BizChildDataSyncDTO dto) {
        mappingService.resyncChildData(dto);
    }

    /**
         * 子流程输出回写父数据（完成时点按输出映射把子数据值写回父数据映射列，
         * 父表行以子行数为准增/减）；版本冲突自动重试，仍冲突告警不阻断流程推进
         *
         * @param dto 同步参数（目标=父数据 / 源=子数据 / 映射=outputMapping）
         */
    @Override
    @Transaction
    public void writeBackData(BizChildDataSyncDTO dto) {
        mappingService.writeBackData(dto);
    }

    /**
         * 回填业务数据-流程关联记录的实例ID（子实例启动后调用）
         *
         * @param relId      流程关联记录ID（可为空，空操作）
         * @param instanceId 流程实例ID（可为空，空操作）
         */
    @Override
    public void bindFlowRelInstance(Long relId, Long instanceId) {
        mappingService.bindFlowRelInstance(relId, instanceId);
    }

    @Override
    public BizStartFormDTO getStartForm(Long businessId, Long workflowId, Long dataId, String device) {
        return formInitService.getStartForm(businessId, workflowId, dataId, device);
    }
}
