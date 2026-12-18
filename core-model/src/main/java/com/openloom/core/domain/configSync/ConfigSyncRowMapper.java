package com.openloom.core.domain.configSync;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.Navigate;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.flow.FlowConst;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 配置同步行映射器：在「实体对象」与「属性名 → 属性值 的完整快照」之间转换，并提供业务键与引用提取能力。
 * <p>
 * 快照只含 {@code @Column} 标注的持久化字段（排除 {@code @Navigate} 等派生属性），
 * 因此原样写回时不会带上与表结构无关的嵌套对象。
 */
@XSlf4j
@Component
public class ConfigSyncRowMapper {
    /**
     * 引用键名集合：内容 JSON 中这些键的值视为对象 ID，命中源侧对象索引即可建立依赖边
     */
    private static final Set<String> REF_ID_KEYS = Set.of(
            "businessId", "moduleId", "dictId", "modelId", "modelFieldId", "fieldId", "viewId", "workflowId",
            "pageId", "apiId", "scriptId", "queryPlanId", "beforeHookId", "afterHookId",
            "refModelId", "refBusinessId", "refModuleId", "baseViewId", "mainModelId", "parentId",
            "definitionId", "sourceViewId");
    /**
     * 字典编码引用键名集合：字典已参与同步，编码由同步包构建器解析到源侧字典对象
     */
    private static final Set<String> DICT_CODE_KEYS = Set.of("dictCode");
    /**
     * 在线组件类型前缀：设计器把组件类型写作 {@code x-online-{code}}
     */
    private static final String ONLINE_COMP_TYPE_PREFIX = "x-online-";

    /**
     * 实体对象转行快照
     *
     * @param entity 实体对象
     * @return 属性名 → 属性值（仅持久化字段）
     */
    public Map<String, Object> toRow(Object entity) {
        var row = new LinkedHashMap<String, Object>();
        for (var field : persistentFields(entity.getClass())) {
            row.put(field.getName(), BeanUtils.getFieldValue(entity, field.getName()));
        }
        return row;
    }

    /**
     * 持久化字段：平台实体的持久化字段用 {@code @TableColumn} 声明，少量历史实体用 easy-query 的 {@code @Column}，
     * 两者取并集；{@code @Navigate} 派生属性与静态/瞬态字段不属于表结构，必须排除。
     *
     * @param clazz 实体类型
     * @return 持久化字段（含父类字段）
     */
    private static List<Field> persistentFields(Class<?> clazz) {
        var fields = new ArrayList<Field>();
        for (var field : BeanUtils.getAllFields(clazz)) {
            if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())) {
                continue;
            }
            if (field.isAnnotationPresent(Navigate.class)) {
                continue;
            }
            if (field.isAnnotationPresent(TableColumn.class) || field.isAnnotationPresent(Column.class)) {
                fields.add(field);
            }
        }
        return fields;
    }

    /**
     * 行快照转实体对象（按实体属性类型反序列化，跨数据库方言写入时保持类型安全）
     *
     * @param entityClass 实体类型
     * @param row         行快照
     * @param <T>         实体类型
     * @return 实体对象
     */
    public <T> T toEntity(Class<T> entityClass, Map<String, Object> row) {
        return JsonUtils.deserialize(JsonUtils.serialize(row), entityClass);
    }

    /**
     * 读取行快照中的属性值
     *
     * @param row  行快照
     * @param prop 属性名
     * @return 属性值，不存在返回 null
     */
    public Object value(Map<String, Object> row, String prop) {
        return row == null ? null : row.get(prop);
    }

    /**
     * 读取行快照中的属性值并转换为 Long
     *
     * @param row  行快照
     * @param prop 属性名
     * @return 数值，非数字或缺失返回 null
     */
    public Long longValue(Map<String, Object> row, String prop) {
        var value = value(row, prop);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String str && StringUtils.isNotEmpty(str)) {
            try {
                return Long.valueOf(str.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /**
     * 计算业务键：按对象类型声明的业务键属性顺序拼接，用于正式区同 ID 行的身份判定
     *
     * @param kind 对象类型
     * @param row  行快照
     * @return 业务键字符串
     */
    public String businessKey(SyncObjectKind kind, Map<String, Object> row) {
        var parts = new ArrayList<String>();
        for (var field : kind.getBusinessKeyFields()) {
            var value = value(row, field);
            parts.add(value == null ? "" : String.valueOf(value));
        }
        return String.join("/", parts);
    }

    /**
     * 计算版本行业务键：外键 + 版本号
     *
     * @param kind 对象类型
     * @param row  版本行快照
     * @return 业务键字符串
     */
    public String versionBusinessKey(SyncObjectKind kind, Map<String, Object> row) {
        return value(row, kind.getVersionForeignKey()) + "/" + value(row, "version");
    }

    /**
     * 提取行内引用的对象 ID：类型化 ID 字段 + 内容 JSON 中的引用键（递归扫描）
     * <p>
     * 返回的 ID 只是「候选引用」，由调用方对照源侧对象索引判定真实依赖关系，
     * 因此用户、角色、部门等不在同步范围内的 ID 会被自然忽略。
     *
     * @param row 行快照
     * @return 引用 ID 集合（保持出现顺序，去重）
     */
    public Set<Long> collectRefIds(Map<String, Object> row) {
        var ids = new LinkedHashSet<Long>();
        for (var entry : row.entrySet()) {
            var name = entry.getKey();
            if (REF_ID_KEYS.contains(name)) {
                var id = toLong(entry.getValue());
                if (id != null) {
                    ids.add(id);
                    continue;
                }
            }
            var nested = parseJson(entry.getValue());
            if (nested != null) {
                walkJson(nested, node -> {
                    if (node instanceof Map<?, ?> map) {
                        for (var e : map.entrySet()) {
                            if (REF_ID_KEYS.contains(String.valueOf(e.getKey()))) {
                                var id = toLong(e.getValue());
                                if (id != null) {
                                    ids.add(id);
                                }
                            }
                        }
                    }
                });
            }
        }
        return ids;
    }

    /**
     * 提取行内引用的字典 ID（字典通常随闭包进包；未被索引进包时由预检做存在性校验）
     *
     * @param row 行快照
     * @return 字典 ID 集合
     */
    public Set<Long> collectDictIds(Map<String, Object> row) {
        var ids = new LinkedHashSet<Long>();
        var self = toLong(value(row, "dictId"));
        if (self != null) {
            ids.add(self);
        }
        for (var entry : row.entrySet()) {
            var nested = parseJson(entry.getValue());
            if (nested == null) {
                continue;
            }
            walkJson(nested, node -> {
                if (node instanceof Map<?, ?> map) {
                    var id = toLong(map.get("dictId"));
                    if (id != null) {
                        ids.add(id);
                    }
                }
            });
        }
        return ids;
    }

    /**
     * 提取行内的字典编码引用（由同步包构建器解析到源侧字典对象，解析不到时预检兜底校验）
     *
     * @param row 行快照
     * @return 字典编码集合
     */
    public Set<String> collectDictCodes(Map<String, Object> row) {
        var codes = new LinkedHashSet<String>();
        for (var entry : row.entrySet()) {
            var nested = parseJson(entry.getValue());
            if (nested == null) {
                continue;
            }
            walkJson(nested, node -> {
                if (node instanceof Map<?, ?> map) {
                    for (var key : DICT_CODE_KEYS) {
                        var code = map.get(key);
                        if (code instanceof String str && StringUtils.isNotEmpty(str)) {
                            codes.add(str);
                        }
                    }
                }
            });
        }
        return codes;
    }

    /**
     * 提取行内的在线组件编码引用：设计器把组件类型写作 {@code x-online-{code}}，
     * 由同步包构建器解析到源侧组件对象，解析不到时由预检兜底提示
     *
     * @param row 行快照
     * @return 组件编码集合（保持出现顺序，去重）
     */
    public Set<String> collectOnlineCompCodes(Map<String, Object> row) {
        var codes = new LinkedHashSet<String>();
        for (var entry : row.entrySet()) {
            var value = entry.getValue();
            if (value instanceof String str) {
                //先按字面量预筛，避免解析不含组件引用的超大产物 JSON
                if (!str.contains(ONLINE_COMP_TYPE_PREFIX)) {
                    continue;
                }
                value = parseJson(str);
            }
            if (value == null) {
                continue;
            }
            walkJson(value, node -> {
                if (node instanceof Map<?, ?> map) {
                    var type = map.get("type");
                    if (type instanceof String typeText && typeText.startsWith(ONLINE_COMP_TYPE_PREFIX)) {
                        var code = typeText.substring(ONLINE_COMP_TYPE_PREFIX.length()).trim();
                        if (StringUtils.isNotEmpty(code)) {
                            codes.add(code);
                        }
                    }
                }
            });
        }
        return codes;
    }

    /**
     * 提取行内「钉版本」引用：同时含 code 与 version 的节点视为对某对象的指定版本引用（如视图 {code, version}）
     *
     * @param row 行快照
     * @return 钉版本引用集合，元素为 [code, version]
     */
    public Set<List<Object>> collectPinnedRefs(Map<String, Object> row) {
        var refs = new LinkedHashSet<List<Object>>();
        for (var entry : row.entrySet()) {
            var nested = parseJson(entry.getValue());
            if (nested == null) {
                continue;
            }
            walkJson(nested, node -> {
                if (node instanceof Map<?, ?> map) {
                    var code = map.get("code");
                    var version = toLong(map.get("version"));
                    if (code instanceof String str && StringUtils.isNotEmpty(str) && version != null) {
                        refs.add(List.of(str, version));
                    }
                }
            });
        }
        return refs;
    }

    /**
     * 提取行内工作流定义引用的组织业务键（角色/岗位/部门编码、人员账号），
     * 覆盖自定义审批人、抄送人、上一节点指定人员范围、字段权限角色条件、子流程固定发起人。
     * <p>
     * 组织数据由各环境独立维护、不在同步清单内，因此只记录不搬运，供正式区预检引用可解析性。
     *
     * @param row 行快照（工作流主表行或版本表行）
     * @return 组织引用清单（无 definition 属性或不含节点时为空清单）
     */
    public SyncOrgRefs collectOrgRefs(Map<String, Object> row) {
        var refs = new SyncOrgRefs();
        var definition = value(row, "definition");
        if (definition instanceof String str) {
            //先按字面量预筛，避免解析不含节点的大型产物 JSON
            if (!str.contains("\"nodes\"")) {
                return refs;
            }
            definition = parseJson(str);
        }
        if (!(definition instanceof Map<?, ?> def) || !(def.get("nodes") instanceof List<?> nodes)) {
            return refs;
        }
        for (var nodeObj : nodes) {
            if (!(nodeObj instanceof Map<?, ?> node) || !(node.get("properties") instanceof Map<?, ?> props)) {
                continue;
            }
            var type = node.get("type") instanceof String str ? str : "";
            var label = nodeLabel(node);
            switch (type) {
                case FlowConst.TYPE_MANUAL -> {
                    var custom = assignees(props.get("customAssignees"));
                    if (custom != null) {
                        refs.getManualAssignees().put(label, custom);
                        if (usesStaticAssignees(props.get("assigneeType")) && !custom.hasAny()) {
                            refs.getWarnings().add("人工节点[" + label + "]未配置任何审批人（角色/岗位/部门/人员均为空），"
                                    + "运行期将按「未匹配到审批人」策略处理");
                        }
                    }
                    var scope = assignees(props.get("prevAssigneeScope"));
                    if (scope != null && scope.hasAny()) {
                        refs.getPrevScopes().put(label, scope);
                    }
                    addFieldPermRoleCodes(refs.getFieldPermRoleCodes(), props.get("fieldPerm"));
                }
                case FlowConst.TYPE_CC -> {
                    var custom = assignees(props.get("customRecipients"));
                    if (custom != null) {
                        refs.getCcRecipients().put(label, custom);
                        if (!custom.hasAny()) {
                            refs.getWarnings().add("抄送节点[" + label + "]未配置任何抄送人，运行期不会产生抄送记录");
                        }
                    }
                }
                case FlowConst.TYPE_SUBPROCESS -> {
                    if (FlowConst.SUBPROCESS_INITIATOR_FIXED.equals(props.get("initiatorType"))) {
                        addNonEmpty(refs.getInitiatorAccounts(), props.get("initiatorAccount"));
                    }
                }
                case FlowConst.TYPE_START -> addFieldPermRoleCodes(refs.getFieldPermRoleCodes(), props.get("fieldPerm"));
                default -> {
                }
            }
        }
        aggregate(refs);
        return refs;
    }

    /**
     * 汇总节点级业务键到整包索引（正式区按四组集合批量查存在性）
     *
     * @param refs 组织引用清单（就地汇总）
     */
    private static void aggregate(SyncOrgRefs refs) {
        for (var node : refs.getManualAssignees().values()) {
            addNodeCodes(refs, node);
        }
        for (var node : refs.getCcRecipients().values()) {
            addNodeCodes(refs, node);
        }
        for (var node : refs.getPrevScopes().values()) {
            addNodeCodes(refs, node);
        }
        refs.getRoleCodes().addAll(refs.getFieldPermRoleCodes());
        refs.getAccounts().addAll(refs.getInitiatorAccounts());
    }

    /**
     * 把节点级四组业务键汇入整包索引
     *
     * @param refs 组织引用清单（就地汇总）
     * @param node 节点级四组业务键
     */
    private static void addNodeCodes(SyncOrgRefs refs, SyncOrgRefs.NodeAssignees node) {
        refs.getRoleCodes().addAll(node.getRoleCodes());
        refs.getPostCodes().addAll(node.getPostCodes());
        refs.getDeptCodes().addAll(node.getDeptCodes());
        refs.getAccounts().addAll(node.getAccounts());
    }

    /**
     * 审批人来源是否为静态配置：来源缺失按 custom 兼容（与运行时一致），
     * level/model/prev 分别由发起人层级、模型字段、上一节点指定人员动态决定，不存在静态审批人清单
     *
     * @param assigneeType 节点属性中的审批人来源
     * @return true=四组配置全空时运行期必然取不到审批人
     */
    private static boolean usesStaticAssignees(Object assigneeType) {
        var type = assigneeType instanceof String str && StringUtils.isNotEmpty(str)
                ? str : FlowConst.ASSIGNEE_TYPE_CUSTOM;
        return FlowConst.ASSIGNEE_TYPE_CUSTOM.equals(type);
    }

    /**
     * 读取节点级四组业务键（角色/岗位/部门编码、人员账号）
     *
     * @param value 属性值（期望为键值对象）
     * @return 四组业务键；属性缺失或不是对象时返回null
     */
    private static SyncOrgRefs.NodeAssignees assignees(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return null;
        }
        var node = new SyncOrgRefs.NodeAssignees();
        addNonEmpty(node.getRoleCodes(), map.get("roleCodes"));
        addNonEmpty(node.getPostCodes(), map.get("postCodes"));
        addNonEmpty(node.getDeptCodes(), map.get("deptCodes"));
        addNonEmpty(node.getAccounts(), map.get("accounts"));
        return node;
    }

    /**
     * 收集字段权限规则条件中的角色编码（含嵌套条件组的角色叶子条件）
     *
     * @param target    角色编码收集器（原地追加）
     * @param fieldPerm 字段权限配置属性值（期望为键值对象）
     */
    private static void addFieldPermRoleCodes(Set<String> target, Object fieldPerm) {
        if (!(fieldPerm instanceof Map<?, ?> perm) || !(perm.get("rules") instanceof List<?> rules)) {
            return;
        }
        for (var rule : rules) {
            if (rule instanceof Map<?, ?> ruleMap) {
                walkConditionGroupRoleCodes(target, ruleMap.get("when"));
            }
        }
    }

    /**
     * 递归收集条件组里角色叶子条件的角色编码
     *
     * @param target 角色编码收集器（原地追加）
     * @param group  条件组（期望为键值对象；可为null）
     */
    private static void walkConditionGroupRoleCodes(Set<String> target, Object group) {
        if (!(group instanceof Map<?, ?> map)) {
            return;
        }
        if (map.get("roleItems") instanceof List<?> roleItems) {
            for (var item : roleItems) {
                if (item instanceof Map<?, ?> roleMap) {
                    addNonEmpty(target, roleMap.get("roleCodes"));
                }
            }
        }
        if (map.get("groups") instanceof List<?> groups) {
            for (var sub : groups) {
                walkConditionGroupRoleCodes(target, sub);
            }
        }
    }

    /**
     * 把业务键值追加到集合：兼容数组与逗号分隔字符串（空值跳过）
     *
     * @param target 目标集合
     * @param value  业务键值（列表或字符串）
     */
    private static void addNonEmpty(Set<String> target, Object value) {
        switch (value) {
            case null -> {
                return;
            }
            case List<?> list -> {
                for (var item : list) {
                    addNonEmpty(target, item);
                }
            }
            default -> {
                var text = value.toString().trim();
                if (text.isEmpty()) {
                    return;
                }
                for (var part : text.split(",")) {
                    var trimmed = part.trim();
                    if (!trimmed.isEmpty()) {
                        target.add(trimmed);
                    }
                }
            }
        }
    }

    /**
     * 节点展示标签：优先节点名称，其次节点ID
     *
     * @param node 节点 JSON 对象
     * @return 展示标签
     */
    private static String nodeLabel(Map<?, ?> node) {
        var name = node.get("name");
        if (name instanceof String str && StringUtils.isNotEmpty(str)) {
            return str;
        }
        var id = node.get("id");
        return id instanceof String str && StringUtils.isNotEmpty(str) ? str : "未命名";
    }

    /**
     * 递归遍历 JSON 节点（Map/List/标量）
     *
     * @param node     节点
     * @param consumer 节点访问器
     */
    public void walkJson(Object node, java.util.function.Consumer<Object> consumer) {
        if (node == null) {
            return;
        }
        consumer.accept(node);
        if (node instanceof Map<?, ?> map) {
            for (var value : map.values()) {
                walkJson(value, consumer);
            }
        } else if (node instanceof List<?> list) {
            for (var value : list) {
                walkJson(value, consumer);
            }
        }
    }

    /**
     * 解析可能为 JSON 的字符串值（仅解析以 { 或 [ 开头的字符串，其余返回 null）
     *
     * @param value 属性值
     * @return 解析后的 JSON 节点，非 JSON 返回 null
     */
    public Object parseJson(Object value) {
        if (!(value instanceof String str)) {
            return null;
        }
        var trimmed = str.trim();
        if (trimmed.isEmpty() || (trimmed.charAt(0) != '{' && trimmed.charAt(0) != '[')) {
            return null;
        }
        try {
            return JsonUtils.deserialize(trimmed, Object.class);
        } catch (Exception e) {
            log.debug("配置同步忽略无法解析的内容字段: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 将属性值转换为 Long（数字或数字字符串）
     *
     * @param value 属性值
     * @return 数值，非数字返回 null
     */
    public Long toLong(Object value) {
        if (value instanceof Number number) {
            if (value instanceof BigDecimal decimal) {
                return decimal.longValue();
            }
            return number.longValue();
        }
        if (value instanceof String str && StringUtils.isNotEmpty(str)) {
            try {
                return Long.valueOf(str.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
