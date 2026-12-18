package com.openloom.core.service.impl.bizDesign;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.service.bizDesign.IBizWorkflowRefService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.flow.FlowNodeRegistry;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.*;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import static com.openloom.core.service.impl.bizDesign.BizDesignSupport.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignTypes.*;

/**
 * {@code BizDesignService} 拆分协作类：Flow 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDesignFlowService {

    @Inject
    private BizDesignFlowPublishService flowPublishService;
    @Inject
    private BizDesignModelService modelService;
    @Inject
    private IUserService userService;
    @Inject
    private IBizWorkflowRefService workflowRefService;
    @Inject
    private EasyEntityQuery db;

    List<SysBizWorkflowDTO> getWorkflowList(@NotNull(message = "业务ID不能为空") Long businessId) {

        var list = db.queryable(SysBizWorkflowEntity.class)
                .where(workflow -> workflow.businessId().eq(businessId))
                .orderBy(workflow -> workflow.id().asc())
                .select(SysBizWorkflowDTO.class)
                .toList();
        //填充未发布修改标记（草稿与当前生效版本不一致）
        for (SysBizWorkflowDTO dto : list) {
            dto.setHasDraft(hasUnpublishedChanges(dto.getId(), dto.getVersion(), dto.getPublished(), dto.getDefinition()));
        }
        return list;
    
    }

    void addOrUpdateWorkflow(@Validated @NotNull(message = "请求参数不能为空") SysBizWorkflowDTO dto) {

        modelService.assertBusinessMutable(dto.getBusinessId(), "新增或修改工作流");
        //保存（含修改）与发布同口径：绑定外部只读主表的工作流无法将业务数据写回
        assertMainModelNotExternal(dto.getBusinessId());
        flowPublishService.validateWorkflowDefinition(dto);
        //结束消息默认不发：新增与修改入口统一将缺省值落为false
        if (dto.getFinishNotifyEnabled() == null) {
            dto.setFinishNotifyEnabled(false);
        }
        Long workflowId;
        if (dto.getId() == null) {//新增：未发布草稿，版本号0
            assertMainModelWritable(dto.getBusinessId());
            dto.setVersion(0);
            dto.setPublished(false);
            var entity = dto.toEntity();
            //显式取号：紧接着要用这个ID重建引用信号，不依赖拦截器回填主键的隐式契约
            entity.setId(IdUtils.getId());
            if (db.insertable(entity).executeRows() == 0) {
                throw new InsertException();
            }
            workflowId = entity.getId();
        } else {//修改：仅更新草稿内容，不产生版本（版本号/发布状态以库中值覆盖，防止前端篡改）
            var dbEntity = db.queryable(SysBizWorkflowEntity.class).whereById(dto.getId()).firstOrNull();
            AssertUtils.isTrue(dbEntity != null, "ID[" + dto.getId() + "]不存在");
            dto.setVersion(dbEntity.getVersion());
            dto.setPublished(dbEntity.getPublished());
            if (db.updatable(dto.toEntity()).executeRows() == 0) {
                throw new UpdateException();
            }
            workflowId = dto.getId();
        }
        //草稿内容变了信号随之变：非事务单写方法，重建失败只清残留行记日志，不影响保存结果
        workflowRefService.rebuildQuietly(workflowId);
    
    }

    /**
         * 工作流新增准入校验：业务主表模型必须为物理表且存在「创建时间」字段行。
         * 流程办理对业务数据的修改依赖 create_time 列做变更日志分片路由键（BizDataService.updateDataRow），
         * 该列跟随对应字段行建列（BizDataService.tableColumns），主表缺该字段行即无法安全办理流程
         * （今天缺 create_time 只在办理时报错，此处前移为准入）；
         * version 字段行可选：存在则办理走乐观锁 CAS 与不相交合并，缺省则按 id 直写（并发更新为最后写入者胜）；
         * 主表为数据库视图时整体拦截（流程办理需要写入主表数据，视图只读）；
         * 前端「新增工作流」按钮按同口径禁用，此处兜底防接口绕过。仅拦新增：create_time 字段行不可删除，存量工作流不受影响
         *
         * @param businessId 业务ID
         */
    void assertMainModelWritable(Long businessId) {

        var mainModel = db.queryable(SysBizDataModelEntity.class)
                .where(m -> m.businessId().eq(businessId))
                .where(m -> m.modelType().eq(MODEL_TYPE_MAIN))
                .firstOrNull();
        boolean hasCreateTime = false;
        if (mainModel != null) {
            AssertUtils.isFalse(BizDesignSupport.isDbView(mainModel),
                    "业务主表模型为数据库视图，无法新增工作流（流程办理需要写入主表数据，数据库视图只读）");
            var fieldKeys = new HashSet<String>();
            for (var f : db.queryable(SysBizDataModelFieldEntity.class)
                    .where(f -> f.modelId().eq(mainModel.getId())).toList()) {
                fieldKeys.add(f.getFieldKey());
            }
            hasCreateTime = fieldKeys.contains("create_time");
        }
        AssertUtils.isTrue(hasCreateTime, "业务主表模型缺少创建时间字段，无法新增工作流（流程办理的变更记录依赖创建时间做年份分片）");
    
    }

    /**
         * 工作流保存/发布绑定的主表只读准入：主表为外部只读数据源时整体拒绝
         *
         * <p>工作流办理需要写入主表业务数据，外部数据源只读，因此在工作流保存（含修改）与发布入口统一拦截。</p>
         *
         * @param businessId 业务ID
         */
    void assertMainModelNotExternal(Long businessId) {

        var mainModel = db.queryable(SysBizDataModelEntity.class)
                .where(m -> m.businessId().eq(businessId))
                .where(m -> m.modelType().eq(MODEL_TYPE_MAIN))
                .firstOrNull();
        AssertUtils.isFalse(mainModel != null && BizQueryConstants.STORAGE_EXTERNAL.equals(mainModel.getStorageType()),
                "业务主表模型为外部只读数据源，无法保存或发布工作流（流程办理需要写入主表数据）");
    
    }

    Map<String, Object> getWorkflowDetail(@NotNull(message = "工作流ID不能为空") Long workflowId) {

        var workflow = db.queryable(SysBizWorkflowEntity.class).whereById(workflowId).firstOrNull();
        AssertUtils.isTrue(workflow != null, "工作流不存在");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("workflow", BeanUtils.copyProperties(workflow, SysBizWorkflowDTO.class));
        //当前生效版本的定义（版本表取 version=主表version 的记录）
        String effectiveDefinition = null;
        if (Boolean.TRUE.equals(workflow.getPublished()) && workflow.getVersion() != null) {
            var ver = db.queryable(SysBizWorkflowVersionEntity.class)
                    .where(v -> v.workflowId().eq(workflowId))
                    .where(v -> v.version().eq(workflow.getVersion()))
                    .firstOrNull();
            if (ver != null) {
                effectiveDefinition = ver.getDefinition();
            }
        }
        result.put("effectiveDefinition", effectiveDefinition);
        result.put("hasUnpublishedChanges", hasUnpublishedChanges(workflowId, workflow.getVersion(), workflow.getPublished(), workflow.getDefinition()));
        return result;
    
    }

    /**
         * 是否有未发布的草稿修改：未发布且草稿非空，或草稿与当前生效版本定义不一致
         */
    boolean hasUnpublishedChanges(Long workflowId, Integer currentVersion, Boolean published, String definition) {

        if (StringUtils.isEmpty(definition)) {
            return false;
        }
        if (!Boolean.TRUE.equals(published)) {
            return true;
        }
        if (workflowId == null || currentVersion == null) {
            return true;
        }
        var ver = db.queryable(SysBizWorkflowVersionEntity.class)
                .where(v -> v.workflowId().eq(workflowId))
                .where(v -> v.version().eq(currentVersion))
                .firstOrNull();
        if (ver == null) {
            return true;
        }
        return !Objects.equals(ver.getDefinition(), definition);
    
    }

    EasyPageResult<SysBizWorkflowVersionDTO> getWorkflowVersions(@Validated @NotNull(message = "查询参数不能为空") BizWorkflowVersionPageQuery query) {

        return db.queryable(SysBizWorkflowVersionEntity.class)
                .where(v -> v.workflowId().eq(query.getWorkflowId()))
                .orderBy(v -> v.version().desc())
                .select(SysBizWorkflowVersionDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
    
    }

    String getVersionDefinition(@NotNull(message = "工作流ID不能为空") Long workflowId,
                                       @NotNull(message = "版本号不能为空") Integer version) {

        var ver = db.queryable(SysBizWorkflowVersionEntity.class)
                .where(v -> v.workflowId().eq(workflowId))
                .where(v -> v.version().eq(version))
                .firstOrNull();
        return ver == null ? null : ver.getDefinition();
    
    }

    SysBizWorkflowEntity getWorkflowById(@NotNull(message = "工作流ID不能为空") Long workflowId) {

        return db.queryable(SysBizWorkflowEntity.class).whereById(workflowId).firstOrNull();
    
    }

    List<String> publishWorkflow(@NotNull(message = "工作流ID不能为空") Long workflowId,
                                        @NotBlank(message = "发布方式不能为空") String mode,
                                        String description) {

        var workflow = db.queryable(SysBizWorkflowEntity.class).whereById(workflowId).firstOrNull();
        AssertUtils.isTrue(workflow != null, "工作流不存在");
        modelService.assertBusinessMutable(workflow.getBusinessId(), "发布工作流");
        assertMainModelNotExternal(workflow.getBusinessId());
        AssertUtils.isTrue(StringUtils.isNotEmpty(workflow.getDefinition()), "工作流草稿为空，无法发布");
        AssertUtils.isTrue("RELEASE".equals(mode) || "RELEASE_EDIT".equals(mode), "发布方式不合法");
        //子流程引用环检测：运行期 enterSubprocess 是无界递归，成环的流程一跑到该节点就栈溢出（整个事务回滚）
        assertSubprocessAcyclic(workflowId, workflow.getDefinition());
        //子流程映射聚合写入硬校验：跨级聚合目标不是数组类型时阻断发布（运行期会静默忽略该映射项）
        assertSubprocessMappingWritable(workflow.getBusinessId(), workflow.getDefinition());
        //条件分支表达式硬校验：方法调用/语法错误在发布前拦截（覆盖校验机制上线前保存的存量草稿）
        flowPublishService.validateConditionExpressions(workflow.getDefinition());
        //组织引用形态校验：草稿可能由旧版框架包写入，发布前同样拦截非业务键引用
        flowPublishService.validateOrgReferences(workflow.getDefinition());
        //发布前扫描草稿的字段权限配置：警告不阻断发布，由前端在发布成功后展示给设计者
        var warnings = flowPublishService.collectFieldPermWarnings(workflow);
        //组织引用启用状态警告：引用的角色/岗位/部门/人员已停用时提示设计者
        warnings.addAll(flowPublishService.collectOrgRefWarnings(workflow));
        //子流程配置完整性警告：与字段权限警告同口径，只提示不阻断
        warnings.addAll(collectSubprocessWarnings(workflow));
        //节点策略配置警告（删除策略/人员范围提示）：只提示不阻断
        warnings.addAll(flowPublishService.collectNodePolicyWarnings(workflow));
        if ("RELEASE".equals(mode)) {//全新发布：版本号+1，草稿快照为新版本，不影响在途
            int maxVersion = db.queryable(SysBizWorkflowVersionEntity.class)
                    .where(v -> v.workflowId().eq(workflowId))
                    .select(SysBizWorkflowVersionDTO.class)
                    .toList().stream()
                    .mapToInt(v -> v.getVersion() == null ? 0 : v.getVersion())
                    .max().orElse(0);
            int newVersion = maxVersion + 1;
            var ver = new SysBizWorkflowVersionEntity();
            ver.setWorkflowId(workflowId);
            ver.setVersion(newVersion);
            ver.setDefinition(workflow.getDefinition());
            ver.setSource("RELEASE");
            ver.setDescription(description);
            if (db.insertable(ver).executeRows() == 0) {
                throw new InsertException();
            }
            workflow.setVersion(newVersion);
        } else {//修改发布：覆盖当前生效版本内容，版本号不变，影响在途
            AssertUtils.isTrue(workflow.getVersion() != null, "当前没有生效版本，请使用全新发布");
            var ver = db.queryable(SysBizWorkflowVersionEntity.class)
                    .where(v -> v.workflowId().eq(workflowId))
                    .where(v -> v.version().eq(workflow.getVersion()))
                    .firstOrNull();
            AssertUtils.isTrue(ver != null, "当前生效版本记录不存在，请使用全新发布");
            //结构变化一律拒绝：在途实例只存版本号引用，节点/令牌状态必须能映射到版本定义
            FlowDefinition draftDef = JsonUtils.deserialize(workflow.getDefinition(), FlowDefinition.class);
            FlowDefinition verDef = JsonUtils.deserialize(ver.getDefinition(), FlowDefinition.class);
            AssertUtils.isTrue(draftDef != null && verDef != null && draftDef.sameStructure(verDef),
                    "检测到结构变化，修改发布将破坏在途流程的节点映射，请使用「全新发布」");
            ver.setDefinition(workflow.getDefinition());
            ver.setSource("RELEASE_EDIT");
            if (StringUtils.isNotEmpty(description)) {
                ver.setDescription(description);
            }
            if (db.updatable(ver).executeRows() == 0) {
                throw new UpdateException();
            }
        }
        workflow.setPublished(true);
        if (db.updatable(workflow).executeRows() == 0) {
            throw new UpdateException();
        }
        //发布改变草稿与版本快照两处信号；本方法在事务内，重建失败必须抛出让整体回滚，
        //静默吞掉在 PostgreSQL/Kingbase/Gauss 上是最坏情况（事务已 abort，主写入回滚但方法返回「成功」）
        workflowRefService.rebuild(workflowId);
        return warnings;
    
    }

    /**
         * 子流程引用环检测：从本次发布的定义出发，沿「被引工作流当前已发布版本的定义」追踪子流程引用，
         * 回到本次发布的工作流即成环，拒绝发布
         * <p>只沿已发布版本追：运行中的环每条边都是发布态定义，未发布的引用链会在其自身发布时被本检测拦下。
         * 被引工作流不存在/未发布/定义缺失时按「追不下去」处理——运行期到该节点自会报错，发布不替运行时背所有配置校验</p>
         *
         * @param workflowId      本次发布的工作流ID（环的起点与终点）
         * @param draftDefinition 本次发布的草稿定义
         * @throws ArgumentException 引用链回到自身时抛出
         */
    void assertSubprocessAcyclic(Long workflowId, String draftDefinition) {

        var seen = new HashSet<Long>();
        seen.add(workflowId);
        var queue = new ArrayDeque<Long>();
        collectSubWorkflowIds(draftDefinition, queue);
        while (!queue.isEmpty()) {
            var current = queue.poll();
            if (current.equals(workflowId)) {
                throw new ArgumentException("子流程引用成环：流程[" + workflowId + "]经子流程引用链回到自身，请调整子流程配置后再发布");
            }
            if (!seen.add(current)) {
                continue;
            }
            var sub = db.queryable(SysBizWorkflowEntity.class).whereById(current).firstOrNull();
            if (sub == null || sub.getVersion() == null) {
                continue;
            }
            var version = db.queryable(SysBizWorkflowVersionEntity.class)
                    .where(v -> v.workflowId().eq(current))
                    .where(v -> v.version().eq(sub.getVersion()))
                    .firstOrNull();
            if (version != null && StringUtils.isNotEmpty(version.getDefinition())) {
                collectSubWorkflowIds(version.getDefinition(), queue);
            }
        }
    
    }

    /**
         * 收集流程定义中全部子流程节点引用的工作流ID（格式非法或未配置的节点跳过）
         */
    void collectSubWorkflowIds(String definition, Collection<Long> ids) {

        if (StringUtils.isEmpty(definition)) {
            return;
        }
        FlowDefinition def;
        try {
            def = JsonUtils.deserialize(definition, FlowDefinition.class);
        } catch (RuntimeException e) {
            //与 FlowRefScanner 同口径：定义异常不阻断发布，运行期自会暴露
            return;
        }
        if (def == null || def.getNodes() == null) {
            return;
        }
        for (var node : def.getNodes()) {
            if (node == null || !FlowNodeRegistry.isSubprocessType(node.getType())) {
                continue;
            }
            var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Subprocess.class);
            if (props == null || StringUtils.isEmpty(props.getDefinitionId())) {
                continue;
            }
            try {
                ids.add(Long.valueOf(props.getDefinitionId().trim()));
            } catch (NumberFormatException ignored) {
                //引用格式非法，运行期会报错，不在发布期兜底
            }
        }
    
    }

    /**
         * 子流程映射硬校验：跨级聚合（源为一对多明细列、目标为单值容器）要求目标字段为数组类型；
         * 子表整表映射（{@code 子模型code$*}）要求两端同为整表且两侧子表与主表关系一致。
         * <p>运行期不合法的映射项会被静默忽略（只有日志告警），配了却不生效最难排查，故发布期直接阻断；
         * 子工作流缺失/未发布等配置问题交由警告清单提示，不在此重复拦截。</p>
         *
         * @param businessId      本次发布工作流所属业务ID
         * @param draftDefinition 本次发布的草稿定义
         * @throws ArgumentException 存在聚合目标非数组类型、或整表映射混配/关系不一致的映射项时抛出（合并全部违规项）
         */
    void assertSubprocessMappingWritable(Long businessId, String draftDefinition) {

        var subNodes = BizDesignValidationSupport.subprocessNodesOf(draftDefinition);
        if (subNodes.isEmpty()) {
            return;
        }
        var parentCtx = loadMappingModelCtx(businessId);
        var errors = new ArrayList<String>();
        for (var node : subNodes) {
            var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Subprocess.class);
            if (props == null || StringUtils.isEmpty(props.getDefinitionId())) {
                continue;
            }
            var childCtx = loadChildMappingCtx(props.getDefinitionId());
            if (childCtx == null) {
                continue;//子工作流缺失由警告清单提示
            }
            BizDesignValidationSupport.checkAggregateMapping(errors, "输入映射", node.getName(), props.getInputMapping(), childCtx, parentCtx);
            BizDesignValidationSupport.checkAggregateMapping(errors, "输出映射", node.getName(), props.getOutputMapping(), parentCtx, childCtx);
            BizDesignValidationSupport.checkWholeTableMapping(errors, "输入映射", node.getName(), props.getInputMapping(), childCtx, parentCtx);
            BizDesignValidationSupport.checkWholeTableMapping(errors, "输出映射", node.getName(), props.getOutputMapping(), parentCtx, childCtx);
        }
        if (!errors.isEmpty()) {
            throw new ArgumentException("子流程映射配置错误：" + String.join("；", errors));
        }
    
    }

    /**
         * 加载业务的映射校验上下文（主表列/子表列字段类型 + 一对一子表code）
         *
         * @param businessId 业务ID
         * @return 映射校验上下文
         */
    MappingModelCtx loadMappingModelCtx(Long businessId) {

        var mainFieldTypes = new LinkedHashMap<String, String>();
        var subFieldTypes = new LinkedHashMap<String, Map<String, String>>();
        var subRelations = new LinkedHashMap<String, String>();
        for (var model : modelService.getDataModelList(businessId)) {
            var fieldTypes = new LinkedHashMap<String, String>();
            for (var field : modelService.getModelFieldList(model.getId())) {
                fieldTypes.put(field.getFieldKey(), field.getType());
            }
            if (MODEL_TYPE_MAIN.equals(model.getModelType())) {
                mainFieldTypes.putAll(fieldTypes);
            } else if (MODEL_TYPE_SUB.equals(model.getModelType()) && StringUtils.isNotEmpty(model.getCode())) {
                subFieldTypes.put(model.getCode(), fieldTypes);
                subRelations.put(model.getCode(), model.getRelation());
            }
        }
        return new MappingModelCtx(mainFieldTypes, subFieldTypes, subRelations);
    
    }

    /**
         * 按子流程节点的 definitionId 加载子业务的映射校验上下文（格式非法/工作流不存在时返回null）
         *
         * @param definitionId 子流程节点配置的工作流ID文本
         * @return 子业务模型上下文；无法解析时 null
         */
    MappingModelCtx loadChildMappingCtx(String definitionId) {

        var subWorkflow = querySubWorkflow(definitionId);
        return subWorkflow == null ? null : loadMappingModelCtx(subWorkflow.getBusinessId());
    
    }

    /**
         * 按 definitionId 文本查询子工作流（非数字/不存在时返回null）
         *
         * @param definitionId 子流程节点配置的工作流ID文本
         * @return 子工作流；无法解析时 null
         */
    SysBizWorkflowEntity querySubWorkflow(String definitionId) {

        long subWorkflowId;
        try {
            subWorkflowId = Long.parseLong(definitionId.trim());
        } catch (NumberFormatException e) {
            return null;
        }
        return db.queryable(SysBizWorkflowEntity.class).whereById(subWorkflowId).firstOrNull();
    
    }

    /**
         * 扫描子流程节点的配置完整性，产出发布期警告（只提示不阻断）。
         * <p>四类问题都不适合硬阻断：子工作流缺失/未发布在运行期触发时会回退上游节点，有自愈路径；
         * 映射字段悬空只让单条映射项失效；固定发起人漏配在触发时按失败回退处理。</p>
         *
         * @param workflow 待发布的工作流（扫描其草稿定义）
         * @return 警告文案列表，无则空列表
         */
    List<String> collectSubprocessWarnings(SysBizWorkflowEntity workflow) {

        var warnings = new ArrayList<String>();
        var nodes = BizDesignValidationSupport.subprocessNodesOf(workflow.getDefinition());
        if (nodes.isEmpty()) {
            return warnings;
        }
        var parentCtx = loadMappingModelCtx(workflow.getBusinessId());
        for (var node : nodes) {
            var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Subprocess.class);
            collectNodeSubprocessWarnings(warnings, node.getName(), props, parentCtx);
        }
        return warnings;
    
    }

    /**
         * 收集单个子流程节点的配置警告：子工作流状态、固定发起人配置、映射字段存在性
         *
         * @param warnings  警告收集器（原地追加）
         * @param nodeName  子流程节点名
         * @param props     子流程节点属性（可为null）
         * @param parentCtx 本次发布业务的模型上下文
         */
    void collectNodeSubprocessWarnings(List<String> warnings, String nodeName,
                                               FlowNodeProps.@Nullable Subprocess props, MappingModelCtx parentCtx) {

        var label = "子流程节点[" + nodeName + "]";
        if (props == null) {
            warnings.add(label + "未配置工作流" + SUBPROCESS_FAIL_HINT);
            return;
        }
        var subWorkflow = resolveSubWorkflowRef(warnings, label, props.getDefinitionId());
        if (subWorkflow == null) {
            return;
        }
        if (!Boolean.TRUE.equals(subWorkflow.getPublished())) {
            warnings.add(label + "配置的子工作流[" + subWorkflow.getName() + "]未发布" + SUBPROCESS_FAIL_HINT);
        }
        if (FlowConst.SUBPROCESS_INITIATOR_FIXED.equals(props.getInitiatorType())) {
            if (StringUtils.isEmpty(props.getInitiatorAccount())) {
                warnings.add(label + "的发起人配置为固定人员但未选择人员" + SUBPROCESS_FAIL_HINT);
            } else if (userService.getListByAccounts(List.of(props.getInitiatorAccount().trim())).isEmpty()) {
                warnings.add(label + "的固定发起人账号[" + props.getInitiatorAccount() + "]不存在，触发时将取不到发起人"
                        + SUBPROCESS_FAIL_HINT);
            }
        }
        var childCtx = loadMappingModelCtx(subWorkflow.getBusinessId());
        BizDesignValidationSupport.collectMappingWarnings(warnings, label, "输入映射", props.getInputMapping(), childCtx, "子流程业务", parentCtx, "当前业务");
        BizDesignValidationSupport.collectMappingWarnings(warnings, label, "输出映射", props.getOutputMapping(), parentCtx, "当前业务", childCtx, "子流程业务");
    
    }

    /**
         * 解析并查询子流程节点引用的子工作流（缺失/格式非法/不存在时写警告并返回null）
         *
         * @param warnings     警告收集器（原地追加）
         * @param label        子流程节点标签
         * @param definitionId 子流程节点配置的工作流ID文本（可为null）
         * @return 子工作流；无法解析或不存在时 null
         */
    SysBizWorkflowEntity resolveSubWorkflowRef(List<String> warnings, String label, @Nullable String definitionId) {

        if (StringUtils.isEmpty(definitionId)) {
            warnings.add(label + "未配置工作流" + SUBPROCESS_FAIL_HINT);
            return null;
        }
        long subWorkflowId;
        try {
            subWorkflowId = Long.parseLong(definitionId.trim());
        } catch (NumberFormatException e) {
            warnings.add(label + "配置的子工作流ID[" + definitionId + "]格式不合法" + SUBPROCESS_FAIL_HINT);
            return null;
        }
        var subWorkflow = db.queryable(SysBizWorkflowEntity.class).whereById(subWorkflowId).firstOrNull();
        if (subWorkflow == null) {
            warnings.add(label + "配置的子工作流不存在(ID: " + subWorkflowId + ")" + SUBPROCESS_FAIL_HINT);
        }
        return subWorkflow;
    
    }
}
