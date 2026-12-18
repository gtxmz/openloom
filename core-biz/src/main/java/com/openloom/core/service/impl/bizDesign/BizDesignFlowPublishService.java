package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.DeleteException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.flow.FieldPermEvaluator;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.service.bizDesign.IBizWorkflowRefService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.post.IPostService;
import com.openloom.core.service.dept.IDeptService;
import com.openloom.core.utils.ConditionExprValidator;
import com.openloom.core.service.impl.flow.FlowNodeRegistry;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotNull;

import java.util.*;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import static com.openloom.core.service.impl.bizDesign.BizDesignSupport.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignTypes.*;

/**
 * {@code BizDesignService} 拆分协作类：FlowPublish 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDesignFlowPublishService {

    @Inject
    private BizDesignModelService modelService;
    @Inject
    private IDeptService deptService;
    @Inject
    private IPostService postService;
    @Inject
    private IUserService userService;
    @Inject
    private IBizWorkflowRefService workflowRefService;
    @Inject
    private EasyEntityQuery db;

    /**
         * 扫描人工/开始节点的字段权限配置，产出发布期警告（只提示不阻断）。
         * <p>以下问题都不适合硬阻断：字段/子表列悬空引用只让单条规则失效；必填与隐藏的矛盾配置
         * 取决于规则顺序与条件；角色被删除/停用后覆盖规则自然失效；整表只读时行权限无处生效。
         * 由设计者按提示自行收敛。</p>
         * <p>未启用 fieldPerm 的节点保持历史「全部字段可编辑」行为，不参与扫描，存量流程零打扰。</p>
         * <p>系统维护字段（BASIC_FIELD_KEYS 清单，值由服务端生成、字段规则下拉不可选）只读是其应有状态，
         * 配置侧无法也无需调整，不参与必填/派生只读类警告。</p>
         *
         * @param workflow 待发布的工作流（扫描其草稿定义）
         * @return 警告文案列表，无则空列表
         */
    List<String> collectFieldPermWarnings(SysBizWorkflowEntity workflow) {

        var warnings = new LinkedHashSet<String>();
        FlowDefinition def = JsonUtils.deserialize(workflow.getDefinition(), FlowDefinition.class);
        if (def == null) {
            return new ArrayList<>();
        }
        var permNodes = def.getNodes().stream()
                .filter(n -> FlowNodeRegistry.isFormEditableType(n.getType()))
                .toList();
        //先按原始 properties 粗筛，避免为未启用字段权限的流程白跑一遍模型与字段查询
        var configured = permNodes.stream()
                .anyMatch(n -> n.getProperties() != null && n.getProperties().get("fieldPerm") != null);
        if (!configured) {
            return new ArrayList<>();
        }

        var models = modelService.getDataModelList(workflow.getBusinessId());
        var mainModel = models.stream().filter(m -> MODEL_TYPE_MAIN.equals(m.getModelType())).findFirst().orElse(null);
        if (mainModel == null) {
            return new ArrayList<>();
        }
        var fields = modelService.getModelFieldList(mainModel.getId());
        var fieldNameByKey = new HashMap<String, String>(fields.size());
        var requiredKeys = new LinkedHashSet<String>();
        var derivedKeys = new LinkedHashSet<String>();
        for (var field : fields) {
            fieldNameByKey.put(field.getFieldKey(), field.getName());
            //系统维护字段（值由服务端生成，字段规则里不可选）只读是其应有状态，配置侧无法也无需调整，不参与只读类警告
            if (BASIC_FIELD_KEYS.contains(field.getFieldKey())) {
                continue;
            }
            if (Boolean.TRUE.equals(field.getRequired())) {
                requiredKeys.add(field.getFieldKey());
            }
            if (Boolean.TRUE.equals(field.getDerived())) {
                derivedKeys.add(field.getFieldKey());
            }
        }
        //子表按模型 code 参与权限判定（与前端提交数据的键一致）；列键=子表code$列fieldKey
        var subNameByCode = new LinkedHashMap<String, String>();
        var subColumnsByCode = new LinkedHashMap<String, Map<String, String>>();
        for (var model : models) {
            if (!MODEL_TYPE_SUB.equals(model.getModelType()) || StringUtils.isEmpty(model.getCode())) {
                continue;
            }
            subNameByCode.put(model.getCode(), model.getName());
            var columns = new LinkedHashMap<String, String>();
            for (var field : modelService.getModelFieldList(model.getId())) {
                columns.put(field.getFieldKey(), field.getName());
            }
            subColumnsByCode.put(model.getCode(), columns);
        }
        //启用中的角色（按业务编码）：角色删除/停用后覆盖规则不再命中，发布期提示设计者收敛
        var enabledRoles = new LinkedHashMap<String, String>();
        for (var role : db.queryable(SysRoleEntity.class).where(r -> r.enable().eq(true)).toList()) {
            enabledRoles.put(role.getCode(), role.getName());
        }

        for (var node : permNodes) {
            boolean startNode = FlowNodeRegistry.isStartType(node.getType());
            FlowNodeProps.FieldPerm perm;
            if (startNode) {
                var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Start.class);
                perm = props == null ? null : props.getFieldPerm();
            } else {
                var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
                perm = props == null ? null : props.getFieldPerm();
            }
            if (perm == null) {
                continue;
            }
            var label = (startNode ? "开始节点[" : "人工节点[") + node.getName() + "]";
            var entries = new ArrayList<RuleEntry>();
            if (perm.getRules() != null) {
                for (int i = 0; i < perm.getRules().size(); i++) {
                    entries.add(new RuleEntry("第" + (i + 1) + "条规则", perm.getRules().get(i)));
                }
            }
            var permsByField = new HashMap<String, Set<String>>();
            for (var entry : entries) {
                var rule = entry.rule();
                var key = rule.getFieldKey();
                if (StringUtils.isEmpty(key)) {
                    continue;
                }
                var address = BizDesignValidationSupport.fieldAddressLabel(key, fieldNameByKey, subNameByCode, subColumnsByCode);
                if (address == null) {
                    warnings.add(label + entry.label() + "引用了不存在的字段/子表列(" + key + ")，该规则不会生效");
                    continue;
                }
                if (!VALID_FIELD_PERMS.contains(BizDesignValidationSupport.normalizePermKey(rule.getPerm()))) {
                    warnings.add(label + entry.label() + "的权限值[" + rule.getPerm() + "]不合法，运行时将按只读处理");
                }
                permsByField.computeIfAbsent(key, _ -> new HashSet<>())
                        .add(FieldPermEvaluator.normalizePerm(rule.getPerm()));
                var rowPerm = rule.getRowPerm();
                if (rowPerm != null) {
                    if (!subNameByCode.containsKey(key)) {
                        warnings.add(label + entry.label() + "配置了明细行权限，但" + address + "不是子表整表，行权限不会生效");
                    } else if (!FieldPermEvaluator.isWritable(rule.getPerm())
                            && (Boolean.TRUE.equals(rowPerm.getCreate()) || Boolean.TRUE.equals(rowPerm.getUpdate())
                            || Boolean.TRUE.equals(rowPerm.getDelete()))) {
                        warnings.add(label + entry.label() + "的整表权限为只读/隐藏，配置的行权限不会生效");
                    }
                }
                if (rule.getWhen() != null) {
                    for (var roleItem : BizDesignValidationSupport.collectRoleConditions(rule.getWhen())) {
                        var op = roleItem.getOperator() == null ? "" : roleItem.getOperator().trim();
                        if (!"in".equalsIgnoreCase(op) && !"notIn".equalsIgnoreCase(op)
                                && !"includesAll".equalsIgnoreCase(op)) {
                            warnings.add(label + entry.label() + "的角色条件算子[" + op + "]不合法，运行时判为不命中");
                            continue;
                        }
                        var roleCodes = roleItem.getRoleCodes() == null ? List.<String>of() : roleItem.getRoleCodes();
                        if (roleCodes.isEmpty()) {
                            warnings.add("notIn".equalsIgnoreCase(op)
                                    ? label + entry.label() + "的角色条件（不包含）未选择角色，该条件对所有人成立"
                                    : label + entry.label() + "的角色条件未选择角色，该条件不会命中");
                            continue;
                        }
                        for (var roleCode : roleCodes) {
                            if (roleCode != null && !enabledRoles.containsKey(roleCode)) {
                                warnings.add(label + entry.label() + "引用的角色编码[" + roleCode + "]不存在或已停用，该角色条件不会命中");
                            }
                        }
                    }
                }            }
            for (var entry : permsByField.entrySet()) {
                var key = entry.getKey();
                var perms = entry.getValue();
                var address = BizDesignValidationSupport.fieldAddressLabel(key, fieldNameByKey, subNameByCode, subColumnsByCode);
                if (perms.contains(FieldPermEvaluator.PERM_REQUIRED) && perms.contains(FieldPermEvaluator.PERM_HIDDEN)) {
                    warnings.add(label + "的" + address + "同时配置了必填与隐藏，最终结果取决于规则顺序与条件，建议收敛");
                }
                if (derivedKeys.contains(key) && perms.contains(FieldPermEvaluator.PERM_REQUIRED)) {
                    warnings.add(label + "的派生字段[" + fieldNameByKey.get(key) + "]配置了必填，派生字段豁免必填校验，规则不会生效");
                }
            }
            if (startNode) {
                //开始节点还承载发起/流程编辑表单：设计期必填在只读/隐藏下无人能填
                for (var key : requiredKeys) {
                    var perms = permsByField.get(key);
                    var writable = perms != null && (perms.contains(FieldPermEvaluator.PERM_REQUIRED)
                            || perms.contains(FieldPermEvaluator.PERM_EDITABLE));
                    if (!writable) {
                        warnings.add(label + "的设计期必填字段[" + fieldNameByKey.get(key) + "]在当前配置下只读或隐藏，发起表单将无法填写");
                    }
                }
            }
        }
        return new ArrayList<>(warnings);
    
    }

    /**
         * 节点策略配置警告（只提示不阻断）：开始节点删除策略在运行期的实际后果、
         * 人工节点「提示人员范围」开关在非 prev 来源或范围全空时（选人弹窗不会展示范围提示）
         *
         * @param workflow 待发布的工作流（扫描其草稿定义）
         * @return 警告文案列表，无则空列表
         */
    List<String> collectNodePolicyWarnings(SysBizWorkflowEntity workflow) {

        var warnings = new ArrayList<String>();
        FlowDefinition def = JsonUtils.deserialize(workflow.getDefinition(), FlowDefinition.class);
        if (def == null) {
            return warnings;
        }
        var startNode = def.getStartNode();
        if (startNode != null) {
            var startProps = FlowNodeProps.convert(startNode.getProperties(), FlowNodeProps.Start.class);
            var policy = startProps == null ? null : startProps.getDeletePolicy();
            var normalized = FlowConst.normalizeDeletePolicy(policy);
            var label = "开始节点[" + startNode.getName() + "]";
            if (policy != null && !FlowConst.DELETE_POLICIES.contains(policy)) {
                warnings.add(label + "的删除策略[" + policy + "]不合法，运行时将按「退回后不可删」处理");
            }
            if (FlowConst.DELETE_POLICY_ALWAYS.equals(normalized)) {
                if (startProps != null && Boolean.FALSE.equals(startProps.getDeleteDataOnCancel())) {
                    warnings.add(label + "允许退回后删除：删除会清空流程痕迹与未生效修改，业务数据保留（未开启「同步删除业务数据」），需业务侧自行处置");
                } else {
                    warnings.add(label + "允许退回后删除：删除会清空流程痕迹与未生效修改，新增数据流程会同时删除业务数据");
                }
            }
            if (FlowConst.DELETE_POLICY_NEVER.equals(normalized)) {
                warnings.add(label + "禁止任何情况删除：发起人无法自行删除草稿与退回待办，只能提交或由管理员强制结束");
            }
        }
        for (var node : def.getNodes()) {
            if (!FlowNodeRegistry.isManualType(node.getType())) {
                continue;
            }
            var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
            if (props == null) {
                continue;
            }
            var label = "人工节点[" + node.getName() + "]";
            if (Boolean.TRUE.equals(props.getPrevScopeTip())) {
                if (!FlowConst.ASSIGNEE_TYPE_PREV.equals(props.getAssigneeType())) {
                    warnings.add(label + "开启了人员范围提示，但审批人来源不是「由上一节点指定人员」，选人弹窗不会展示该提示");
                } else {
                    var scope = props.getPrevAssigneeScope();
                    if (scope == null || !scope.hasAny()) {
                        warnings.add(label + "开启了人员范围提示，但未配置角色/岗位/部门范围，选人弹窗不会展示该提示（不限制人员时不提示）");
                    }
                }
            }
            BizDesignValidationSupport.collectLevelAscendWarnings(props, label, warnings);
        }
        return warnings;
    
    }

    void rollbackWorkflow(@NotNull(message = "工作流ID不能为空") Long workflowId,
                                 @NotNull(message = "版本号不能为空") Integer version) {

        var workflow = db.queryable(SysBizWorkflowEntity.class).whereById(workflowId).firstOrNull();
        AssertUtils.isTrue(workflow != null, "工作流不存在");
        modelService.assertBusinessMutable(workflow.getBusinessId(), "回退工作流版本");
        AssertUtils.isTrue(db.queryable(SysBizWorkflowVersionEntity.class)
                .where(v -> v.workflowId().eq(workflowId))
                .where(v -> v.version().eq(version))
                .any(), "版本[" + version + "]不存在");
        //仅改变当前生效版本号，草稿内容保留
        workflow.setVersion(version);
        workflow.setPublished(true);
        if (db.updatable(workflow).executeRows() == 0) {
            throw new UpdateException();
        }
    
    }

    void saveWorkflowVersion(@NotNull(message = "工作流ID不能为空") Long workflowId,
                                    @NotNull(message = "版本号不能为空") Integer version,
                                    String definition, String description) {

        var workflow = db.queryable(SysBizWorkflowEntity.class).whereById(workflowId).firstOrNull();
        AssertUtils.isTrue(workflow != null, "工作流不存在");
        modelService.assertBusinessMutable(workflow.getBusinessId(), "编辑工作流版本");
        AssertUtils.isTrue(StringUtils.isNotEmpty(definition), "版本内容不能为空");
        validateWorkflowDefinition(definition, workflow.getBusinessId(), true);
        var ver = db.queryable(SysBizWorkflowVersionEntity.class)
                .where(v -> v.workflowId().eq(workflowId))
                .where(v -> v.version().eq(version))
                .firstOrNull();
        AssertUtils.isTrue(ver != null, "版本[" + version + "]不存在");
        //结构变化一律拒绝：版本行结构从创建起恒不变，否则引用该版本的在途实例状态无法映射
        FlowDefinition newDef = JsonUtils.deserialize(definition, FlowDefinition.class);
        FlowDefinition oldDef = JsonUtils.deserialize(ver.getDefinition(), FlowDefinition.class);
        AssertUtils.isTrue(newDef != null && oldDef != null && newDef.sameStructure(oldDef),
                "检测到结构变化，版本定义的节点结构不可变，请使用「全新发布」");
        //覆盖该版本定义，草稿与其他版本不受影响
        ver.setDefinition(definition);
        ver.setSource("RELEASE_EDIT");
        if (StringUtils.isNotEmpty(description)) {
            ver.setDescription(description);
        }
        if (db.updatable(ver).executeRows() == 0) {
            throw new UpdateException();
        }
        //该版本的信号随之变化：非事务单写方法，重建失败只清残留行记日志，不影响保存结果
        workflowRefService.rebuildQuietly(workflowId);
    
    }

    /**
         * 校验工作流定义：必须是合法JSON；开始节点PC视图在修改/发布时必填，人工/开始节点绑定的PC/移动视图必须存在、属于当前业务且平台匹配
         * 新增时仅落空画布（尚无视图可绑），不强制开始节点PC视图
         *
         * @param dto 工作流DTO（含定义JSON与业务ID）
         */
    void validateWorkflowDefinition(SysBizWorkflowDTO dto) {

        validateWorkflowDefinition(dto.getDefinition(), dto.getBusinessId(), dto.getId() != null);
    
    }

    /**
         * 校验工作流定义：必须是合法JSON；人工/开始节点绑定的PC/移动视图必须存在、属于当前业务且平台匹配
         *
         * @param definition       工作流定义JSON（为空时跳过校验）
         * @param businessId       业务ID
         * @param requireStartView 开始节点PC视图是否必填（新建空画布为false，修改/版本保存为true）
         */
    void validateWorkflowDefinition(String definition, Long businessId, boolean requireStartView) {

        if (StringUtils.isEmpty(definition)) {
            return;
        }
        Object parsed;
        try {
            parsed = JsonUtils.deserialize(definition);
        } catch (Exception e) {
            throw new BusinessException("工作流定义不是合法的JSON");
        }
        if (!(parsed instanceof Map<?, ?> def)) {
            throw new BusinessException("工作流定义不是合法的JSON");
        }
        if (!(def.get("nodes") instanceof List<?> nodes)) {
            return;
        }
        for (Object nodeObj : nodes) {
            if (!(nodeObj instanceof Map<?, ?> node)) {
                continue;
            }
            var nodeType = node.get("type") instanceof String s ? s : null;
            boolean isStart = FlowNodeRegistry.isStartType(nodeType);
            if (!isStart && !FlowNodeRegistry.isManualType(nodeType)) {
                continue;
            }
            if (node.get("properties") instanceof Map<?, ?> props) {
                String nodeLabel = isStart ? "开始节点" : "人工节点";
                //开始节点PC视图在修改/发布时必填（承载新增/流程编辑表单界面）；新建空画布不强制；人工节点保持历史宽容口径
                checkNodeView(businessId, props.get("pcView"), "PC视图", true, nodeLabel, requireStartView && isStart);
                checkNodeView(businessId, props.get("mobileView"), "移动视图", false, nodeLabel, false);
            }
        }
        validateConditionExpressions(definition);
        //组织引用形态校验：引用值必须是当前环境的业务编码/账号（拦截旧版保存的组织ID）
        validateOrgReferences(definition);
    
    }

    /**
         * 校验工作流定义中的条件分支表达式：条件节点 properties.conditions[].expression 逐条做 SnEL 安全与语法校验
         * （不支持方法调用/@bean 引用；须为合法表达式），保存、发布与求值三层统一拦截
         *
         * @param definition 工作流定义JSON（为空或JSON不合法时静默跳过，JSON合法性由调用方负责）
         */
    void validateConditionExpressions(String definition) {

        if (StringUtils.isEmpty(definition)) {
            return;
        }
        Object parsed;
        try {
            parsed = JsonUtils.deserialize(definition);
        } catch (Exception e) {
            //JSON 合法性由 validateWorkflowDefinition 负责，此处静默跳过
            return;
        }
        if (!(parsed instanceof Map<?, ?> def) || !(def.get("nodes") instanceof List<?> nodes)) {
            return;
        }
        for (Object nodeObj : nodes) {
            if (!(nodeObj instanceof Map<?, ?> node) || !FlowNodeRegistry.isConditionType(
                    node.get("type") instanceof String s ? s : null)) {
                continue;
            }
            if (!(node.get("properties") instanceof Map<?, ?> props) || !(props.get("conditions") instanceof List<?> conditions)) {
                continue;
            }
            String nodeName = node.get("name") instanceof String name ? name : String.valueOf(node.get("id"));
            for (Object condObj : conditions) {
                if (condObj instanceof Map<?, ?> cond && cond.get("expression") instanceof String expression
                        && StringUtils.isNotEmpty(expression)) {
                    ConditionExprValidator.assertValid(expression,
                            "条件节点[" + nodeName + "]分支[" + cond.get("label") + "]");
                }
            }
        }
    
    }

    /**
         * 校验工作流定义中的组织引用形态：角色/岗位/部门引用必须命中当前环境的业务编码，人员引用必须命中账号，
         * 否则直接拒绝保存/发布。工作流内容只保存环境无关的业务键，旧版框架包写入的组织ID、
         * 跨环境直接搬运的失效引用都在此拦截
         *
         * @param definition 工作流定义JSON（为空或JSON不合法时静默跳过，JSON合法性由调用方负责）
         */
    void validateOrgReferences(String definition) {

        var refs = BizDesignValidationSupport.collectOrgRefs(definition);
        if (refs == null) {
            return;
        }
        var missing = new ArrayList<String>();
        BizDesignValidationSupport.addMissingRefs(missing, "角色编码", refs.roleCodes(),
                refs.roleCodes().isEmpty() ? List.of() : db.queryable(SysRoleEntity.class)
                        .where(role -> role.code().in(refs.roleCodes()))
                        .selectColumn(role -> role.code()).toList());
        BizDesignValidationSupport.addMissingRefs(missing, "岗位编码", refs.postCodes(),
                refs.postCodes().isEmpty() ? List.of() : postService.getListByCodes(new ArrayList<>(refs.postCodes()))
                        .stream().map(post -> post.getCode()).toList());
        BizDesignValidationSupport.addMissingRefs(missing, "部门编码", refs.deptCodes(),
                refs.deptCodes().isEmpty() ? List.of() : deptService.getListByCodes(new ArrayList<>(refs.deptCodes()))
                        .stream().map(dept -> dept.getCode()).toList());
        BizDesignValidationSupport.addMissingRefs(missing, "人员账号", BizDesignSupport.upperAll(refs.accounts()),
                BizDesignSupport.upperAll(userService.getListByAccounts(new ArrayList<>(refs.accounts())).stream()
                        .map(user -> user.getAccount()).toList()));
        if (!missing.isEmpty()) {
            throw new BusinessException("工作流引用的组织数据在当前环境中不存在：" + String.join("；", missing)
                    + "。请重新选择（旧版按组织ID保存的配置需重新选择后保存）");
        }
    
    }

    /**
         * 发布期组织引用警告（只提示不阻断）：引用的角色/岗位/部门/人员已停用，运行期将解析不到对应人员；
         * 人工/抄送节点四组配置全空，运行期按未匹配到人员处理
         *
         * @param workflow 待发布的工作流（扫描其草稿定义）
         * @return 警告文案列表，无则空列表
         */
    List<String> collectOrgRefWarnings(SysBizWorkflowEntity workflow) {

        var warnings = new ArrayList<String>();
        var refs = BizDesignValidationSupport.collectOrgRefs(workflow.getDefinition());
        if (refs != null) {
            if (!refs.roleCodes().isEmpty()) {
                var disabled = db.queryable(SysRoleEntity.class)
                        .where(role -> role.code().in(refs.roleCodes()))
                        .where(role -> role.enable().eq(false))
                        .selectColumn(role -> role.code()).toList();
                if (!disabled.isEmpty()) {
                    warnings.add("工作流引用的角色编码" + disabled + "已停用，相关审批人/抄送/字段权限运行时将解析不到");
                }
            }
            if (!refs.postCodes().isEmpty()) {
                var disabled = postService.getListByCodes(new ArrayList<>(refs.postCodes())).stream()
                        .filter(post -> !Boolean.TRUE.equals(post.getEnable()))
                        .map(post -> post.getCode()).toList();
                if (!disabled.isEmpty()) {
                    warnings.add("工作流引用的岗位编码" + disabled + "已停用，相关审批人/抄送运行时将解析不到");
                }
            }
            if (!refs.deptCodes().isEmpty()) {
                var disabled = deptService.getListByCodes(new ArrayList<>(refs.deptCodes())).stream()
                        .filter(dept -> !Boolean.TRUE.equals(dept.getEnable()))
                        .map(dept -> dept.getCode()).toList();
                if (!disabled.isEmpty()) {
                    warnings.add("工作流引用的部门编码" + disabled + "已停用，相关审批人/抄送运行时将解析不到");
                }
            }
            if (!refs.accounts().isEmpty()) {
                var disabled = userService.getListByAccounts(new ArrayList<>(refs.accounts())).stream()
                        .filter(user -> !Boolean.TRUE.equals(user.getEnable()))
                        .map(user -> user.getAccount()).toList();
                if (!disabled.isEmpty()) {
                    warnings.add("工作流引用的人员账号" + disabled + "已停用，运行时将取不到审批人");
                }
            }
        }
        warnings.addAll(collectEmptyAssigneeWarnings(workflow));
        return warnings;
    
    }

    /**
         * 扫描人工/抄送节点的自定义成员配置：四组均为空时提示运行期取不到人员
         *
         * @param workflow 待发布的工作流（扫描其草稿定义）
         * @return 警告文案列表，无则空列表
         */
    List<String> collectEmptyAssigneeWarnings(SysBizWorkflowEntity workflow) {

        var warnings = new ArrayList<String>();
        FlowDefinition def = JsonUtils.deserialize(workflow.getDefinition(), FlowDefinition.class);
        if (def == null || def.getNodes() == null) {
            return warnings;
        }
        for (var node : def.getNodes()) {
            if (FlowNodeRegistry.isManualType(node.getType())) {
                var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
                if (props != null && FlowConst.ASSIGNEE_TYPE_CUSTOM.equals(
                        StringUtils.isEmpty(props.getAssigneeType()) ? FlowConst.ASSIGNEE_TYPE_CUSTOM : props.getAssigneeType())
                        && BizDesignValidationSupport.isEmptyAssignees(props.getCustomAssignees())) {
                    warnings.add("人工节点[" + node.getName() + "]未配置任何审批人（角色/岗位/部门/人员均为空），"
                            + "运行期将按「未匹配到审批人」策略处理");
                }
            } else if (FlowNodeRegistry.isCcType(node.getType())) {
                var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Cc.class);
                if (props != null && BizDesignValidationSupport.isEmptyAssignees(props.getCustomRecipients())) {
                    warnings.add("抄送节点[" + node.getName() + "]未配置任何抄送人，运行期不会产生抄送记录");
                }
            }
        }
        return warnings;
    
    }

    /**
         * 校验节点视图引用：存在、属于当前业务、平台匹配（pcView仅PC系，mobileView仅移动系）；
         * required 为 true 时视图引用不可为空。
         * 支持新格式 {code, version} 与旧格式 视图ID字符串
         *
         * @param businessId 业务ID
         * @param viewRef    节点视图引用（新格式 {code, version} 或旧格式 视图ID字符串；可为空）
         * @param label      视图标签（PC视图/移动视图）
         * @param pc         true=PC系视图；false=移动系视图
         * @param nodeLabel  节点标签（人工节点/开始节点）
         * @param required   是否必填（为空且必填时报错）
         */
    void checkNodeView(Long businessId, Object viewRef, String label, boolean pc, String nodeLabel, boolean required) {

        if (viewRef == null) {
            if (required) {
                throw new BusinessException("工作流" + nodeLabel + "未配置" + label);
            }
            return;
        }
        String prefix = "工作流" + nodeLabel + "选择的" + label;
        if (viewRef instanceof Map<?, ?> refMap) {//新格式：{code, version}
            Object codeObj = refMap.get("code");
            String code = codeObj instanceof String s ? s : null;
            AssertUtils.isTrue(StringUtils.isNotEmpty(code), prefix + "缺少视图编码");
            var view = db.queryable(SysBizViewEntity.class)
                    .where(v -> v.businessId().eq(businessId))
                    .where(v -> v.code().eq(code))
                    .firstOrNull();
            AssertUtils.isTrue(view != null, prefix + "不存在");
            assertViewPlatform(view, label, pc, nodeLabel);
            int version = refMap.get("version") instanceof Number n ? n.intValue() : 0;
            //允许当前生效版本（历史数据钉住的版本可能不是版本表最大值）或版本表中仍存在的版本
            AssertUtils.isTrue(version >= 1, prefix + "版本[" + version + "]不存在");
            if (!Objects.equals(version, view.getVersion())) {
                var exists = db.queryable(SysBizViewVersionEntity.class)
                        .where(v -> v.viewId().eq(view.getId()))
                        .where(v -> v.version().eq(version))
                        .any();
                AssertUtils.isTrue(exists, prefix + "版本[" + version + "]不存在");
            }
            return;
        }
        if (viewRef instanceof String viewId && !viewId.isEmpty()) {//旧格式：视图ID
            long viewIdLong;
            try {
                viewIdLong = Long.parseLong(viewId);
            } catch (NumberFormatException e) {
                throw new BusinessException(prefix + "不存在");
            }
            var view = db.queryable(SysBizViewEntity.class).whereById(viewIdLong).firstOrNull();
            AssertUtils.isTrue(view != null, prefix + "不存在");
            AssertUtils.isTrue(businessId != null && businessId.equals(view.getBusinessId()),
                    prefix + "不属于当前业务");
            assertViewPlatform(view, label, pc, nodeLabel);
        }
    
    }

    /**
         * 校验视图平台匹配（pcView仅PC系，mobileView仅移动系）
         *
         * @param view      视图实体
         * @param label     视图标签（PC视图/移动视图）
         * @param pc        true=PC系视图；false=移动系视图
         * @param nodeLabel 节点标签（人工节点/开始节点）
         */
    void assertViewPlatform(SysBizViewEntity view, String label, boolean pc, String nodeLabel) {

        boolean platformMatch = pc
                ? List.of("pc", "all", "base_pc", "base_all").contains(view.getType())
                : List.of("mobile", "all", "base_mobile", "base_all").contains(view.getType());
        AssertUtils.isTrue(platformMatch, "工作流" + nodeLabel + "选择的" + label + "类型与平台不匹配");
    
    }

    void deleteWorkflow(@NotNull(message = "工作流ID不能为空") Long workflowId) {

        var workflow = db.queryable(SysBizWorkflowEntity.class).whereById(workflowId).firstOrNull();
        AssertUtils.isTrue(workflow != null, "工作流ID[" + workflowId + "]不存在");
        modelService.assertBusinessMutable(workflow.getBusinessId(), "删除工作流");
        //仍有未终结流程实例（草稿/进行中/已退回）时不允许删除：草稿同样钉住该工作流版本，删了就无法提交
        var inFlight = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.workflowId().eq(workflowId))
                .where(i -> i.state().in(FlowConst.INSTANCE_UNFINISHED_STATES))
                .count();
        AssertUtils.isTrue(inFlight == 0L, "工作流[" + workflow.getName() + "]仍有" + inFlight
                + "个未终结流程实例（草稿/进行中/已退回），请先处理相关流程后再删除");
        if (db.deletable(SysBizWorkflowEntity.class).whereById(workflowId).executeRows() == 0) {
            throw new DeleteException();
        }
    
    }
}
