package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.service.impl.flow.FlowNodeRegistry;
import org.jspecify.annotations.Nullable;

import java.util.*;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignTypes.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignSupport.*;

/**
 * {@code BizDesignService} 拆分后的包内静态工具与常量宿主（校验/权限/映射族，无状态，不参与事务与容器编排）。
 */
final class BizDesignValidationSupport {
    private BizDesignValidationSupport() {}

    /**
         * 逐条判定字段名绑定是否合规（纯判定，无库访问，便于单测）
         *
         * @param bindings     字段名绑定信号
         * @param expectedKeys 绑定目标ID到期望字段名的映射（字段不存在时不含该ID）
         */
    static void assertFieldNameBindings(List<FieldNameBinding> bindings, Map<Long, String> expectedKeys) {

        for (var binding : bindings) {
            var label = StringUtils.isNotEmpty(binding.componentLabel()) ? binding.componentLabel() : "未命名控件";
            AssertUtils.notNull(binding.modelFieldId(),
                    "控件「" + label + "」的字段名「" + binding.field() + "」未绑定数据模型字段，请重新选择模型字段");
            var expected = expectedKeys.get(binding.modelFieldId());
            AssertUtils.notNull(expected, "控件「" + label + "」绑定的数据模型字段已不存在，请重新选择模型字段");
            AssertUtils.isTrue(expected.equals(binding.field()),
                    "控件「" + label + "」的字段名「" + binding.field() + "」未来自数据模型，请重新选择模型字段");
        }
    
    }

    /**
         * 递归收集组件树中的字段名绑定信号（五类子节点数组；字段名不指向模型字段的组件类型整棵子树跳过）
         *
         * @param components 组件列表节点（非列表结构时忽略）
         * @param result     收集结果
         */
    static void collectFieldNameBindings(Object components, List<FieldNameBinding> result) {

        if (!(components instanceof List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> comp)) {
                continue;
            }
            if (comp.get("type") instanceof String type && FIELD_NAME_FREE_COMPONENT_TYPES.contains(type)) {
                continue;
            }
            if (comp.get("field") instanceof String field && StringUtils.isNotEmpty(field.trim())) {
                result.add(new FieldNameBinding(BizDesignValidationSupport.resolveComponentLabel(comp), field.trim(), BizDesignValidationSupport.toFieldId(comp.get("modelFieldId"))));
            }
            BizDesignValidationSupport.collectFieldNameBindings(comp.get("children"), result);
            BizDesignValidationSupport.collectFieldNameBindings(comp.get("labelChildren"), result);
            BizDesignValidationSupport.collectFieldNameBindings(comp.get("headerChildren"), result);
            BizDesignValidationSupport.collectFieldNameBindings(comp.get("headerRightChildren"), result);
            BizDesignValidationSupport.collectFieldNameBindings(comp.get("footerChildren"), result);
        }
    
    }

    /**
         * 取组件标签用于报错定位（缺失时回落组件类型）
         *
         * @param comp 组件节点
         * @return 组件标签
         */
    static String resolveComponentLabel(Map<?, ?> comp) {

        if (comp.get("label") instanceof String label && StringUtils.isNotEmpty(label)) {
            return label;
        }
        return comp.get("type") instanceof String type ? type : "";
    
    }

    /**
         * 解析组件根层的 modelFieldId（JSON 数字或纯数字字符串）
         *
         * @param value JSON 原始值
         * @return 字段ID或子模型ID；缺失或非ID形态时为 null
         */
    static Long toFieldId(Object value) {

        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            try {
                return Long.valueOf(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    
    }

    /**
         * 解析草稿定义中的子流程节点（定义缺失/非法时返回空清单）
         *
         * @param definitionJson 流程定义JSON
         * @return 子流程节点列表
         */
    static List<FlowNode> subprocessNodesOf(String definitionJson) {

        if (StringUtils.isEmpty(definitionJson)) {
            return List.of();
        }
        FlowDefinition def;
        try {
            def = JsonUtils.deserialize(definitionJson, FlowDefinition.class);
        } catch (RuntimeException e) {
            return List.of();
        }
        return def == null || def.getNodes() == null ? List.of()
                : def.getNodes().stream().filter(n -> n != null && FlowNodeRegistry.isSubprocessType(n.getType())).toList();
    
    }

    /**
         * 校验一组映射的聚合写入合法性：源为一对多明细列且目标为单值容器（主表列/一对一子表列）时，
         * 目标字段必须是数组类型；其余方向（单值直传/广播/同层行序对齐）恒合法
         *
         * @param errors    错误收集器（原地追加）
         * @param label     映射名（输入映射/输出映射）
         * @param nodeName  子流程节点名
         * @param mapping   映射（目标侧寻址键→源侧寻址键）
         * @param targetCtx 目标侧业务模型上下文
         * @param sourceCtx 源侧业务模型上下文
         */
    static void checkAggregateMapping(List<String> errors, String label, String nodeName,
                                              Map<String, String> mapping,
                                              MappingModelCtx targetCtx, MappingModelCtx sourceCtx) {

        if (mapping == null || mapping.isEmpty()) {
            return;
        }
        for (var entry : mapping.entrySet()) {
            var targetAddr = FlowNodeProps.Subprocess.parseAddress(entry.getKey());
            var sourceAddr = FlowNodeProps.Subprocess.parseAddress(entry.getValue());
            if (targetAddr == null || sourceAddr == null) {
                continue;
            }
            if (targetAddr.isWholeTable() || sourceAddr.isWholeTable()) {
                continue;//整表条目由 checkWholeTableMapping 校验（展开后为同关系列对，无聚合风险）
            }
            if (!sourceAddr.isSubColumn() || BizDesignValidationSupport.isOneToOneSub(sourceCtx, sourceAddr.subModelCode())) {
                continue;//源是单值列/一对一子表列：单值语义，无需数组
            }
            var targetType = BizDesignValidationSupport.targetFieldType(targetCtx, targetAddr);
            if (targetType != null && BizDesignValidationSupport.isSingleValueTarget(targetCtx, targetAddr)
                    && !isArrayType(targetType)) {
                errors.add("子流程节点[" + nodeName + "]的" + label + "把明细列[" + entry.getValue()
                        + "]聚合写入字段[" + entry.getKey() + "]，目标字段类型[" + targetType
                        + "]不支持数组，请改为数组(max)或数组(1000)");
            }
        }
    
    }

    /**
         * 校验一组映射的子表整表条目：一端整表时另一端必须同为整表（不能与主表列/子表列混配），
         * 且两端子表与主表的关联关系（一对一/一对多）必须一致——整表按同名列配对、行序对齐，
         * 关系不同则行数语义不同（一对一恒单行、一对多逐行），运行期会静默错位
         *
         * @param errors    错误收集器（原地追加）
         * @param label     映射名（输入映射/输出映射）
         * @param nodeName  子流程节点名
         * @param mapping   映射（目标侧寻址键→源侧寻址键）
         * @param targetCtx 目标侧业务模型上下文
         * @param sourceCtx 源侧业务模型上下文
         */
    static void checkWholeTableMapping(List<String> errors, String label, String nodeName,
                                               Map<String, String> mapping,
                                               MappingModelCtx targetCtx, MappingModelCtx sourceCtx) {

        if (mapping == null || mapping.isEmpty()) {
            return;
        }
        for (var entry : mapping.entrySet()) {
            var targetAddr = FlowNodeProps.Subprocess.parseAddress(entry.getKey());
            var sourceAddr = FlowNodeProps.Subprocess.parseAddress(entry.getValue());
            if (targetAddr == null || sourceAddr == null) {
                continue;//非法寻址键由警告清单提示
            }
            if (targetAddr.isWholeTable() != sourceAddr.isWholeTable()) {
                errors.add("子流程节点[" + nodeName + "]的" + label + "中整表项[目标 " + entry.getKey() + "、源 "
                        + entry.getValue() + "]两端必须同为子表整表，不能与字段混配");
                continue;
            }
            if (!targetAddr.isWholeTable()) {
                continue;
            }
            //子表在各自业务中不存在时无法比较关系，交由警告清单提示
            var targetRelation = targetCtx.subRelations().get(targetAddr.subModelCode());
            var sourceRelation = sourceCtx.subRelations().get(sourceAddr.subModelCode());
            if (targetRelation != null && sourceRelation != null && !targetRelation.equals(sourceRelation)) {
                errors.add("子流程节点[" + nodeName + "]的" + label + "中整表项[目标 " + entry.getKey() + "、源 "
                        + entry.getValue() + "]两侧子表与主表的关系不一致（目标 " + BizDesignValidationSupport.relationName(targetRelation)
                        + "，源 " + BizDesignValidationSupport.relationName(sourceRelation) + "），整表映射要求两侧关系相同");
            }
        }
    
    }

    /**
         * 子表关联关系的中文名（硬校验错误文案用）
         *
         * @param relation 关联关系（ONE_TO_ONE/ONE_TO_MANY）
         * @return 「一对一」或「一对多」
         */
    static String relationName(String relation) {

        return MODEL_RELATION_ONE_TO_ONE.equals(relation) ? "一对一" : "一对多";
    
    }

    /**
         * 取目标字段类型（主表列查主表字段表；子表列按子模型code定位；字段不存在时null）
         *
         * @param ctx  目标侧业务模型上下文
         * @param addr 目标侧寻址键解析结果（可为null）
         * @return 字段类型；不存在时 null
         */
    static String targetFieldType(MappingModelCtx ctx, FlowNodeProps.@Nullable MappingAddress addr) {

        if (addr == null) {
            return null;
        }
        if (!addr.isSubColumn()) {
            return ctx.mainFieldTypes().get(addr.fieldKey());
        }
        var subFields = ctx.subFieldTypes().get(addr.subModelCode());
        return subFields == null ? null : subFields.get(addr.fieldKey());
    
    }

    /**
         * 目标是否单值容器：主表列恒为单值容器；子表列仅一对一时是（一对多按行序对齐，不是聚合目标）
         *
         * @param ctx  目标侧业务模型上下文
         * @param addr 目标侧寻址键解析结果
         * @return true=单值容器
         */
    static boolean isSingleValueTarget(MappingModelCtx ctx, FlowNodeProps.MappingAddress addr) {

        return !addr.isSubColumn() || BizDesignValidationSupport.isOneToOneSub(ctx, addr.subModelCode());
    
    }

    /**
         * 子表 code 是否一对一关联（单值容器语义）
         *
         * @param ctx          业务模型上下文
         * @param subModelCode 子模型code
         * @return true=一对一子表
         */
    static boolean isOneToOneSub(MappingModelCtx ctx, String subModelCode) {

        return MODEL_RELATION_ONE_TO_ONE.equals(ctx.subRelations().get(subModelCode));
    
    }

    /**
         * 校验一组映射的字段存在性（目标与源的寻址键必须在对应侧模型字段表内，含子表列与子表整表键）
         *
         * @param warnings    警告收集器（原地追加）
         * @param label       子流程节点标签
         * @param mappingName 映射名（输入映射/输出映射）
         * @param mapping     映射（目标侧寻址键→源侧寻址键）
         * @param targetCtx   目标侧业务模型上下文
         * @param targetDesc  目标侧业务描述（警告文案用）
         * @param sourceCtx   源侧业务模型上下文
         * @param sourceDesc  源侧业务描述（警告文案用）
         */
    static void collectMappingWarnings(List<String> warnings, String label, String mappingName,
                                               Map<String, String> mapping, MappingModelCtx targetCtx, String targetDesc,
                                               MappingModelCtx sourceCtx, String sourceDesc) {

        if (mapping == null || mapping.isEmpty()) {
            return;
        }
        for (var entry : mapping.entrySet()) {
            if (!BizDesignValidationSupport.mappingAddressExists(targetCtx, entry.getKey())) {
                warnings.add(label + "的" + mappingName + "目标字段[" + entry.getKey() + "]在" + targetDesc
                        + "数据模型中不存在，该映射项不会生效");
            }
            if (!BizDesignValidationSupport.mappingAddressExists(sourceCtx, entry.getValue())) {
                warnings.add(label + "的" + mappingName + "源字段[" + entry.getValue() + "]在" + sourceDesc
                        + "数据模型中不存在，该映射项不会生效");
            }
        }
    
    }

    /**
         * 寻址键在模型上下文中是否存在：整表键查子表 code 是否在册，其余查字段表
         *
         * @param ctx     业务模型上下文
         * @param address 寻址键（可为null）
         * @return true=存在
         */
    static boolean mappingAddressExists(MappingModelCtx ctx, @Nullable String address) {

        var addr = FlowNodeProps.Subprocess.parseAddress(address);
        if (addr == null) {
            return false;
        }
        if (addr.isWholeTable()) {
            return ctx.subRelations().containsKey(addr.subModelCode());
        }
        return BizDesignValidationSupport.targetFieldType(ctx, addr) != null;
    
    }

    /**
         * 收集条件组内嵌的角色条件（含嵌套子组）
         *
         * @param group 条件组，可为 null
         * @return 角色条件列表，无则空列表
         */
    static List<FlowNodeProps.RoleConditionItem> collectRoleConditions(FlowNodeProps.ConditionGroup group) {

        var result = new ArrayList<FlowNodeProps.RoleConditionItem>();
        BizDesignValidationSupport.collectRoleConditions(group, result);
        return result;
    
    }

    /**
         * 收集条件组内嵌的角色条件（递归）
         *
         * @param group  条件组，可为 null
         * @param result 收集结果
         */
    static void collectRoleConditions(FlowNodeProps.ConditionGroup group,
                                              List<FlowNodeProps.RoleConditionItem> result) {

        if (group == null) {
            return;
        }
        if (group.getRoleItems() != null) {
            for (var item : group.getRoleItems()) {
                if (item != null) {
                    result.add(item);
                }
            }
        }
        if (group.getGroups() != null) {
            for (var sub : group.getGroups()) {
                BizDesignValidationSupport.collectRoleConditions(sub, result);
            }
        }
    
    }

    /**
         * 逐级审批配置警告（只提示不阻断）：来源非上级、非或签/配置了完成条件、目标等级未配置
         *
         * @param props    人工节点属性（不为null）
         * @param label    节点展示名
         * @param warnings 警告收集（就地追加）
         */
    static void collectLevelAscendWarnings(FlowNodeProps.Manual props, String label, List<String> warnings) {

        if (!Boolean.TRUE.equals(props.getLevelAscend())) {
            return;
        }
        if (!FlowConst.ASSIGNEE_TYPE_LEVEL.equals(props.getAssigneeType())) {
            warnings.add(label + "开启了逐级审批，但审批人来源不是「上级」，该开关不会生效");
        }
        if (FlowConst.APPROVAL_AND.equals(props.getApprovalMode())) {
            warnings.add(label + "开启了逐级审批，按单签执行（审批后即转交或结束），会签与完成条件配置不会生效");
        } else if (props.getCompletionCondition() != null) {
            warnings.add(label + "开启了逐级审批，完成条件配置不会生效（按单签执行）");
        }
        if (props.getLevelAscendThreshold() == null || props.getLevelAscendThreshold() <= 0) {
            warnings.add(label + "开启了逐级审批，但目标等级未配置或小于1，首轮审批后即结束（等同仅直属上级一人审批）");
        }
    
    }

    /**
         * 字段权限地址转展示名：主表字段、子表整表、子表列（code$colKey）三类
         *
         * @param key               权限规则寻址键
         * @param fieldNameByKey    主表字段名表
         * @param subNameByCode     子表名表
         * @param subColumnsByCode  子表列名表（code→列→名称）
         * @return 展示名；地址不存在时返回 null
         */
    static String fieldAddressLabel(String key, Map<String, String> fieldNameByKey,
                                            Map<String, String> subNameByCode,
                                            Map<String, Map<String, String>> subColumnsByCode) {

        var fieldName = fieldNameByKey.get(key);
        if (fieldName != null) {
            return "字段[" + fieldName + "]";
        }
        var subName = subNameByCode.get(key);
        if (subName != null) {
            return "子表[" + subName + "]";
        }
        var index = key.indexOf(REF_ATTR_SEPARATOR);
        if (index > 0) {
            var code = key.substring(0, index);
            var column = key.substring(index + REF_ATTR_SEPARATOR.length());
            var sub = subNameByCode.get(code);
            var columns = subColumnsByCode.get(code);
            if (sub != null && columns != null && columns.containsKey(column)) {
                return "子表[" + sub + "]列[" + columns.get(column) + "]";
            }
        }
        return null;
    
    }

    /**
         * 权限枚举归一化（仅用于合法性判断，非法值运行时按只读降级）
         *
         * @param perm 原始权限值
         * @return 大写去空格后的权限值；null 返回空串
         */
    static String normalizePermKey(String perm) {

        return perm == null ? "" : perm.trim().toUpperCase(Locale.ROOT);
    
    }

    /**
         * 四组自定义成员配置是否全空（配置对象缺失或无任何业务键）
         *
         * @param custom 四组配置（可为null）
         * @return true=全空
         */
    static boolean isEmptyAssignees(FlowNodeProps.@Nullable CustomAssignees custom) {

        return custom == null || (BizDesignValidationSupport.isEmptyList(custom.getRoleCodes()) && BizDesignValidationSupport.isEmptyList(custom.getPostCodes())
                && BizDesignValidationSupport.isEmptyList(custom.getDeptCodes()) && BizDesignValidationSupport.isEmptyList(custom.getAccounts()));
    
    }

    /**
         * 列表是否为空（null 或忽略空串后无元素）
         *
         * @param values 待判断列表（可为null）
         * @return true=无有效元素
         */
    static boolean isEmptyList(@Nullable List<String> values) {

        return values == null || values.stream().allMatch(StringUtils::isEmpty);
    
    }

    /**
         * 收集工作流定义中的组织引用业务键（角色/岗位/部门编码、人员账号），覆盖自定义审批人、抄送人、
         * 上一节点指定人员范围、字段权限角色条件、子流程固定发起人
         *
         * @param definition 工作流定义JSON（可为null/空/不合法，返回null）
         * @return 引用集合；无节点或JSON不合法时返回null
         */
    static OrgRefs collectOrgRefs(@Nullable String definition) {

        if (StringUtils.isEmpty(definition)) {
            return null;
        }
        Object parsed;
        try {
            parsed = JsonUtils.deserialize(definition);
        } catch (Exception e) {
            return null;
        }
        if (!(parsed instanceof Map<?, ?> def) || !(def.get("nodes") instanceof List<?> nodes)) {
            return null;
        }
        var refs = new OrgRefs(new LinkedHashSet<>(), new LinkedHashSet<>(), new LinkedHashSet<>(), new LinkedHashSet<>());
        for (Object nodeObj : nodes) {
            if (!(nodeObj instanceof Map<?, ?> node) || !(node.get("properties") instanceof Map<?, ?> rawProps)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            var props = (Map<String, Object>) rawProps;
            var type = node.get("type") instanceof String s ? s : "";
            if (FlowNodeRegistry.isManualType(type)) {
                var manual = FlowNodeProps.convert(props, FlowNodeProps.Manual.class);
                if (manual != null) {
                    BizDesignValidationSupport.addAssigneeCodes(refs, manual.getCustomAssignees());
                    BizDesignValidationSupport.addScopeCodes(refs, manual.getPrevAssigneeScope());
                    BizDesignValidationSupport.addFieldPermRoleCodes(refs.roleCodes(), manual.getFieldPerm());
                }
            } else if (FlowNodeRegistry.isCcType(type)) {
                var cc = FlowNodeProps.convert(props, FlowNodeProps.Cc.class);
                if (cc != null) {
                    BizDesignValidationSupport.addAssigneeCodes(refs, cc.getCustomRecipients());
                }
            } else if (FlowNodeRegistry.isSubprocessType(type)) {
                var sub = FlowNodeProps.convert(props, FlowNodeProps.Subprocess.class);
                if (sub != null && FlowConst.SUBPROCESS_INITIATOR_FIXED.equals(sub.getInitiatorType())) {
                    BizDesignValidationSupport.addNonEmpty(refs.accounts(), List.of(sub.getInitiatorAccount()));
                }
            } else if (FlowNodeRegistry.isStartType(type)) {
                var start = FlowNodeProps.convert(props, FlowNodeProps.Start.class);
                if (start != null) {
                    BizDesignValidationSupport.addFieldPermRoleCodes(refs.roleCodes(), start.getFieldPerm());
                }
            }
        }
        return refs;
    
    }

    /**
         * 收集自定义成员四组业务键
         *
         * @param refs   引用集合（原地追加）
         * @param custom 四组配置（可为null）
         */
    static void addAssigneeCodes(OrgRefs refs, FlowNodeProps.@Nullable CustomAssignees custom) {

        if (custom == null) {
            return;
        }
        BizDesignValidationSupport.addNonEmpty(refs.roleCodes(), custom.getRoleCodes());
        BizDesignValidationSupport.addNonEmpty(refs.postCodes(), custom.getPostCodes());
        BizDesignValidationSupport.addNonEmpty(refs.deptCodes(), custom.getDeptCodes());
        BizDesignValidationSupport.addNonEmpty(refs.accounts(), custom.getAccounts());
    
    }

    /**
         * 收集「上一节点指定人员」范围的三组业务键
         *
         * @param refs  引用集合（原地追加）
         * @param scope 范围配置（可为null）
         */
    static void addScopeCodes(OrgRefs refs, FlowNodeProps.@Nullable PrevAssigneeScope scope) {

        if (scope == null) {
            return;
        }
        BizDesignValidationSupport.addNonEmpty(refs.roleCodes(), scope.getRoleCodes());
        BizDesignValidationSupport.addNonEmpty(refs.postCodes(), scope.getPostCodes());
        BizDesignValidationSupport.addNonEmpty(refs.deptCodes(), scope.getDeptCodes());
    
    }

    /**
         * 收集字段权限规则条件中的角色编码（含嵌套条件组）
         *
         * @param roleCodes 角色编码收集器（原地追加）
         * @param fieldPerm 字段权限配置（可为null）
         */
    static void addFieldPermRoleCodes(Set<String> roleCodes, FlowNodeProps.@Nullable FieldPerm fieldPerm) {

        if (fieldPerm == null || fieldPerm.getRules() == null) {
            return;
        }
        for (var rule : fieldPerm.getRules()) {
            if (rule == null || rule.getWhen() == null) {
                continue;
            }
            for (var roleItem : BizDesignValidationSupport.collectRoleConditions(rule.getWhen())) {
                BizDesignValidationSupport.addNonEmpty(roleCodes, roleItem.getRoleCodes());
            }
        }
    
    }

    /**
         * 把非空业务键追加到集合（空串与null跳过）
         *
         * @param target 目标集合
         * @param values 业务键列表（可为null）
         */
    static void addNonEmpty(Set<String> target, @Nullable List<String> values) {

        if (values == null) {
            return;
        }
        for (var value : values) {
            if (StringUtils.isNotEmpty(value)) {
                target.add(value.trim());
            }
        }
    
    }

    /**
         * 求引用差集并写入缺失清单
         *
         * @param missing  缺失清单（原地追加）
         * @param label    引用类型展示名
         * @param refs     引用的业务键集合
         * @param existing 当前环境中已存在的业务键集合
         */
    static void addMissingRefs(List<String> missing, String label, Set<String> refs,
                                       Collection<String> existing) {

        if (refs.isEmpty()) {
            return;
        }
        var exists = new HashSet<>(existing);
        var diff = refs.stream().filter(ref -> !exists.contains(ref)).toList();
        if (!diff.isEmpty()) {
            missing.add(label + diff);
        }
    
    }
}
