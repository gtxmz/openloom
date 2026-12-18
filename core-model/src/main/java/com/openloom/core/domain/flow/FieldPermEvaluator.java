package com.openloom.core.domain.flow;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizData.BizValueKeys;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.flow.definition.FlowNodeProps.ConditionGroup;
import com.openloom.core.domain.flow.definition.FlowNodeProps.ConditionItem;
import com.openloom.core.domain.flow.definition.FlowNodeProps.FieldPerm;
import com.openloom.core.domain.flow.definition.FlowNodeProps.FieldRule;
import com.openloom.core.domain.flow.definition.FlowNodeProps.RoleConditionItem;
import com.openloom.core.domain.flow.definition.FlowNodeProps.RowPerm;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 人工节点字段权限求值器（纯函数、无状态、无外部依赖）。
 *
 * <p><b>前端有一份语义完全相同的实现</b>：openloom-framework
 * {@code src/components/ConditionGroupEditor/evaluate.ts}。两者共用
 * {@code openloom-core/src/test/resources/field-perm-cases.json} 用例集，
 * 任何一侧改动求值语义都必须同步另一侧并补齐用例，否则会出现
 * 「前端判可编辑、后端判越权」的撕裂。</p>
 *
 * <p>核心语义：</p>
 * <ul>
 *   <li>归约：base = mode（缺省 READONLY）→ 按 rules 顺序，fieldKey 匹配的规则覆盖 base，
 *       静态规则（when 为空）恒覆盖，动态规则命中才覆盖，后者胜出</li>
 *   <li>角色约束不是独立配置区，而是规则 when 条件组里的叶子条件（roleItems），
 *       与字段条件任意 AND/OR 嵌套；顺序覆盖对「命中角色」与「未命中角色」一视同仁，
 *       不再有多角色取最宽</li>
 *   <li>所有比较都在 {@link BizValueKeys#normalizedKey} 归一化后的字符串上进行，
 *       期望值的字段类型以被判断字段为准</li>
 *   <li>被引用字段为空时，除 isNull/isNotNull 外一律不命中（含 ne）；匹配空值请显式用 isNull</li>
 *   <li>不命中、不可比、未支持算子、空条件组、嵌套超深一律返回 false 并记 warn；
 *       由于基础模式缺省为只读，效果即保守降级为只读。这里不抛异常，
 *       避免配置错误直接锁死在途审批</li>
 * </ul>
 */
@Slf4j
public final class FieldPermEvaluator {
    /** 基础模式：全部可编辑 */
    public static final String MODE_EDITABLE = "EDITABLE";
    /** 基础模式：全部只读（缺省） */
    public static final String MODE_READONLY = "READONLY";
    /** 字段权限：可编辑 */
    public static final String PERM_EDITABLE = "EDITABLE";
    /** 字段权限：只读 */
    public static final String PERM_READONLY = "READONLY";
    /** 字段权限：必填（隐含可写） */
    public static final String PERM_REQUIRED = "REQUIRED";
    /** 字段权限：隐藏 */
    public static final String PERM_HIDDEN = "HIDDEN";
    /** 条件组最大嵌套深度（与前端配置期限制一致） */
    public static final int MAX_GROUP_DEPTH = 3;
    /** 值来源：与另一字段比较（FlowRefScanner 靠它区分「引用了另一个字段」与「填了个常量」，两处必须同源） */
    public static final String VALUE_TYPE_FIELD = "FIELD";
    /** 组内逻辑：或 */
    private static final String LOGIC_OR = "OR";

    private FieldPermEvaluator() {
    }

    /**
     * 求单个字段的最终权限（无角色上下文：含角色条件的规则一律判不命中）
     *
     * @param perm       字段权限配置；为 null 时按缺省模式返回只读（调用方应先判空：
     *                   null 表示节点未启用字段权限，不应进入本方法）
     * @param fieldKey   目标字段（主表 fieldKey、子模型 code 或 {@code 子模型code$列fieldKey}）
     * @param ctx        求值上下文（= 数据库当前行 merge 本次提交数据）
     * @param fieldTypes 字段类型表（fieldKey → 数据模型字段类型），用于值归一化，可为 null
     * @return 四档权限之一（REQUIRED/EDITABLE/READONLY/HIDDEN）
     */
    public static String resolveField(FieldPerm perm, String fieldKey, Map<String, Object> ctx, Map<String, String> fieldTypes) {
        return resolveField(perm, fieldKey, ctx, fieldTypes, null);
    }

    /**
     * 求单个字段的最终权限（mode → rules 顺序覆盖）
     *
     * <p>规则按数组顺序逐条判定：fieldKey 匹配且条件成立（无 when 视为恒成立）时覆盖结果，
     * 后者胜出。角色条件参与 when 的求值，不再有独立的「角色覆盖取最宽」。</p>
     *
     * @param perm       字段权限配置；为 null 时按缺省模式返回只读
     * @param fieldKey   目标字段
     * @param ctx        求值上下文
     * @param fieldTypes 字段类型表，可为 null
     * @param roleCodes    当前用户角色编码集合，可为 null/空
     * @return 四档权限之一（非法枚举按 READONLY 降级）
     */
    public static String resolveField(FieldPerm perm, String fieldKey, Map<String, Object> ctx,
                                      Map<String, String> fieldTypes, Collection<String> roleCodes) {
        if (perm == null || StringUtils.isEmpty(fieldKey)) {
            return PERM_READONLY;
        }
        var base = MODE_EDITABLE.equalsIgnoreCase(perm.getMode()) ? PERM_EDITABLE : PERM_READONLY;
        if (perm.getRules() == null || perm.getRules().isEmpty()) {
            return base;
        }
        for (FieldRule rule : perm.getRules()) {
            if (rule == null || !fieldKey.equals(rule.getFieldKey())) {
                continue;
            }
            if (rule.getWhen() != null && !evalGroup(rule.getWhen(), ctx, fieldTypes, roleCodes, 1)) {
                continue;
            }
            base = normalizePerm(rule.getPerm());
        }
        return base;
    }

    /**
     * 求子表列的最终权限
     *
     * <p>整表 HIDDEN 时列一律 HIDDEN；否则从整表结果出发，按 rules 顺序命中列规则
     * （{@code 子模型code$列fieldKey}）覆盖，后者胜出；无命中列规则则继承整表结果。</p>
     *
     * @param perm       字段权限配置
     * @param tableKey   子模型 code
     * @param columnKey  子表列 fieldKey
     * @param ctx        求值上下文
     * @param fieldTypes 字段类型表
     * @param roleCodes    当前用户角色编码集合，可为 null/空
     * @return 列权限（四档之一）
     */
    public static String resolveColumnPerm(FieldPerm perm, String tableKey, String columnKey,
                                           Map<String, Object> ctx, Map<String, String> fieldTypes,
                                           Collection<String> roleCodes) {
        if (perm == null || StringUtils.isEmpty(tableKey) || StringUtils.isEmpty(columnKey)) {
            return PERM_READONLY;
        }
        var tablePerm = resolveField(perm, tableKey, ctx, fieldTypes, roleCodes);
        if (PERM_HIDDEN.equals(tablePerm)) {
            return PERM_HIDDEN;
        }
        var key = tableKey + BizDesignFieldConstants.REF_ATTR_SEPARATOR + columnKey;
        var base = tablePerm;
        if (perm.getRules() != null) {
            for (FieldRule rule : perm.getRules()) {
                if (rule == null || !key.equals(rule.getFieldKey())) {
                    continue;
                }
                if (rule.getWhen() != null && !evalGroup(rule.getWhen(), ctx, fieldTypes, roleCodes, 1)) {
                    continue;
                }
                base = normalizePerm(rule.getPerm());
            }
        }
        return base;
    }

    /**
     * 求子表行权限
     *
     * <p>整表结果不可写（READONLY/HIDDEN）时增删改全部禁止；否则取最后一条命中的整表规则，
     * 有效行权限 = 显式配置项，缺省项按该规则 perm 推导（可写→允许，只读/隐藏→禁止）。</p>
     *
     * @param perm     字段权限配置
     * @param tableKey 子模型 code
     * @param ctx      求值上下文
     * @param types    字段类型表
     * @param roleCodes  当前用户角色编码集合，可为 null/空
     * @return 行权限结果（三项均非 null）
     */
    public static RowPermResult resolveRowPerm(FieldPerm perm, String tableKey, Map<String, Object> ctx,
                                               Map<String, String> types, Collection<String> roleCodes) {
        var tablePerm = resolveField(perm, tableKey, ctx, types, roleCodes);
        if (!isWritable(tablePerm)) {
            return new RowPermResult(false, false, false);
        }
        FieldRule lastRule = null;
        if (perm.getRules() != null) {
            for (FieldRule rule : perm.getRules()) {
                if (rule != null && tableKey.equals(rule.getFieldKey())
                        && (rule.getWhen() == null || evalGroup(rule.getWhen(), ctx, types, roleCodes, 1))) {
                    lastRule = rule;
                }
            }
        }
        return effectiveRowPerm(lastRule, MODE_EDITABLE.equalsIgnoreCase(perm.getMode()));
    }

    /**
     * 规则的有效行权限：显式配置优先，缺省项按该规则 perm 推导
     *
     * @param rule     规则（可为 null，表示无规则、按基础模式推导）
     * @param writable 该规则是否可写（rule 为 null 时传基础模式是否可编辑）
     * @return 行权限结果
     */
    private static RowPermResult effectiveRowPerm(FieldRule rule, boolean writable) {
        var allowed = rule == null ? writable : isWritable(rule.getPerm());
        RowPerm rp = rule == null ? null : rule.getRowPerm();
        var create = rp != null && rp.getCreate() != null ? rp.getCreate() : allowed;
        var update = rp != null && rp.getUpdate() != null ? rp.getUpdate() : allowed;
        var delete = rp != null && rp.getDelete() != null ? rp.getDelete() : allowed;
        return new RowPermResult(create, update, delete);
    }

    /**
     * 权限枚举归一化
     *
     * @param perm 原始权限值
     * @return 四档之一；null/未知值按 READONLY 降级
     */
    public static String normalizePerm(String perm) {
        if (PERM_REQUIRED.equalsIgnoreCase(perm)) {
            return PERM_REQUIRED;
        }
        if (PERM_EDITABLE.equalsIgnoreCase(perm)) {
            return PERM_EDITABLE;
        }
        if (PERM_HIDDEN.equalsIgnoreCase(perm)) {
            return PERM_HIDDEN;
        }
        return PERM_READONLY;
    }

    /**
     * 是否可写（EDITABLE 或 REQUIRED）
     *
     * @param perm 权限值
     * @return true 表示允许修改
     */
    public static boolean isWritable(String perm) {
        var normalized = normalizePerm(perm);
        return PERM_EDITABLE.equals(normalized) || PERM_REQUIRED.equals(normalized);
    }

    /**
     * 批量求可编辑字段集合（无角色上下文）
     *
     * @param perm       字段权限配置
     * @param fieldKeys  参与判定的全部字段（主表 fieldKey + 子模型 code）
     * @param ctx        求值上下文
     * @param fieldTypes 字段类型表，可为 null
     * @return 可写字段集合（EDITABLE ∪ REQUIRED，保持入参顺序）
     */
    public static Set<String> resolveEditable(FieldPerm perm, Collection<String> fieldKeys,
                                              Map<String, Object> ctx, Map<String, String> fieldTypes) {
        return resolveEditable(perm, fieldKeys, ctx, fieldTypes, null);
    }

    /**
     * 批量求可编辑字段集合（含角色上下文）
     *
     * @param perm       字段权限配置
     * @param fieldKeys  参与判定的全部字段
     * @param ctx        求值上下文
     * @param fieldTypes 字段类型表，可为 null
     * @param roleCodes    当前用户角色编码集合，可为 null/空
     * @return 可写字段集合（EDITABLE ∪ REQUIRED，保持入参顺序）
     */
    public static Set<String> resolveEditable(FieldPerm perm, Collection<String> fieldKeys,
                                              Map<String, Object> ctx, Map<String, String> fieldTypes,
                                              Collection<String> roleCodes) {
        var editable = new LinkedHashSet<String>();
        if (fieldKeys == null) {
            return editable;
        }
        for (var key : fieldKeys) {
            if (isWritable(resolveField(perm, key, ctx, fieldTypes, roleCodes))) {
                editable.add(key);
            }
        }
        return editable;
    }

    /**
     * 行权限求值结果
     *
     * @param create 是否允许新增行（含复制行）
     * @param update 是否允许编辑已有行
     * @param delete 是否允许删除行
     */
    public record RowPermResult(boolean create, boolean update, boolean delete) {
    }

    /**
     * 条件组求值（无角色上下文：含角色条件的组一律判不命中）
     *
     * @param group      条件组
     * @param ctx        求值上下文
     * @param fieldTypes 字段类型表，可为 null
     * @return true 表示命中；空组、超深、不可比均返回 false
     */
    public static boolean evalGroup(ConditionGroup group, Map<String, Object> ctx, Map<String, String> fieldTypes) {
        return evalGroup(group, ctx, fieldTypes, null, 1);
    }

    /**
     * 条件组求值（含角色上下文，对外入口，深度从 1 起算）
     *
     * @param group      条件组
     * @param ctx        求值上下文
     * @param fieldTypes 字段类型表，可为 null
     * @param roleCodes    当前用户角色编码集合，可为 null/空
     * @return true 表示命中；空组、超深、不可比均返回 false
     */
    public static boolean evalGroup(ConditionGroup group, Map<String, Object> ctx,
                                    Map<String, String> fieldTypes, Collection<String> roleCodes) {
        return evalGroup(group, ctx, fieldTypes, roleCodes, 1);
    }

    /**
     * 条件组求值（递归）
     *
     * @param group      条件组
     * @param ctx        求值上下文
     * @param fieldTypes 字段类型表
     * @param roleCodes    当前用户角色编码集合，可为 null/空
     * @param depth      当前深度（1 起算）
     * @return true 表示命中
     */
    private static boolean evalGroup(ConditionGroup group, Map<String, Object> ctx, Map<String, String> fieldTypes,
                                     Collection<String> roleCodes, int depth) {
        if (group == null) {
            return false;
        }
        if (depth > MAX_GROUP_DEPTH) {
            log.warn("字段权限条件组嵌套超过{}层，超出部分判为不命中", MAX_GROUP_DEPTH);
            return false;
        }
        var and = !LOGIC_OR.equalsIgnoreCase(group.getLogic());
        var results = new ArrayList<Boolean>();
        if (group.getItems() != null) {
            for (var item : group.getItems()) {
                if (item != null) {
                    results.add(evalItem(item, ctx, fieldTypes));
                }
            }
        }
        if (group.getRoleItems() != null) {
            for (var roleItem : group.getRoleItems()) {
                if (roleItem != null) {
                    results.add(evalRoleItem(roleItem, roleCodes));
                }
            }
        }
        if (group.getGroups() != null) {
            for (var sub : group.getGroups()) {
                if (sub != null) {
                    results.add(evalGroup(sub, ctx, fieldTypes, roleCodes, depth + 1));
                }
            }
        }
        //空组判为不命中：宁可保持基础模式，也不让未配置的条件意外放行
        if (results.isEmpty()) {
            return false;
        }
        return and ? !results.contains(false) : results.contains(true);
    }

    /**
     * 角色条件求值
     *
     * <p>in：当前用户拥有任一目标角色；notIn：不拥有任一目标角色（用户无角色时为 true）；
     * includesAll：拥有全部目标角色（空集合恒 false）。目标角色为空时除 notIn 外均不命中。</p>
     *
     * @param item    角色条件项
     * @param roleCodes 当前用户角色编码集合，可为 null/空
     * @return true 表示命中
     */
    private static boolean evalRoleItem(RoleConditionItem item, Collection<String> roleCodes) {
        if (item == null || StringUtils.isEmpty(item.getOperator())) {
            return false;
        }
        var mine = roleCodes == null ? Set.<String>of() : new HashSet<>(roleCodes);
        var targets = item.getRoleCodes() == null ? Set.<String>of() : new HashSet<>(item.getRoleCodes());
        targets.removeIf(StringUtils::isEmpty);
        var op = item.getOperator();
        if ("notIn".equals(op)) {
            return targets.isEmpty() || targets.stream().noneMatch(mine::contains);
        }
        if (targets.isEmpty()) {
            return false;
        }
        return switch (op) {
            case "in" -> targets.stream().anyMatch(mine::contains);
            case "includesAll" -> mine.containsAll(targets);
            default -> {
                log.warn("字段权限角色条件使用了不支持的算子[{}]，判为不命中", op);
                yield false;
            }
        };
    }

    /**
     * 叶子条件求值
     *
     * @param item       条件项
     * @param ctx        求值上下文
     * @param fieldTypes 字段类型表
     * @return true 表示命中
     */
    private static boolean evalItem(ConditionItem item, Map<String, Object> ctx, Map<String, String> fieldTypes) {
        if (StringUtils.isEmpty(item.getFieldKey()) || StringUtils.isEmpty(item.getOperator())) {
            return false;
        }
        var type = fieldTypes == null ? null : fieldTypes.get(item.getFieldKey());
        var actual = normalizeForCompare(type, ctx == null ? null : ctx.get(item.getFieldKey()));
        var op = item.getOperator();
        if ("isNull".equals(op)) {
            return actual == null;
        }
        if ("isNotNull".equals(op)) {
            return actual != null;
        }
        //被引用字段为空：除 isNull/isNotNull 外一律不命中，避免空值参与比较产生歧义
        if (actual == null) {
            return false;
        }
        var expectedRaw = resolveExpectedRaw(item, ctx);
        var expected = normalizeForCompare(type, expectedRaw);
        return switch (op) {
            case "eq" -> expected != null && expected.equals(actual);
            case "ne" -> expected != null && !expected.equals(actual);
            case "like" -> expected != null && actual.contains(expected);
            case "notLike" -> expected != null && !actual.contains(expected);
            case "gt", "ge", "lt", "le" -> compareOp(op, actual, expected);
            case "in" -> {
                var candidates = normalizeAll(expectedRaw, type);
                yield candidates != null && candidates.contains(actual);
            }
            case "notIn" -> {
                var candidates = normalizeAll(expectedRaw, type);
                yield candidates != null && !candidates.contains(actual);
            }
            case "between" -> betweenOp(actual, expectedRaw, type);
            default -> {
                log.warn("字段权限条件使用了不支持的算子[{}]，判为不命中", op);
                yield false;
            }
        };
    }

    /**
     * 取条件的期望原始值：valueType=FIELD 时从上下文按字段名取，否则取配置的常量
     *
     * @param item 条件项
     * @param ctx  求值上下文
     * @return 期望原始值
     */
    private static Object resolveExpectedRaw(ConditionItem item, Map<String, Object> ctx) {
        if (!VALUE_TYPE_FIELD.equalsIgnoreCase(item.getValueType())) {
            return item.getValue();
        }
        if (item.getValue() == null || ctx == null) {
            return null;
        }
        return ctx.get(String.valueOf(item.getValue()));
    }

    /**
     * 大小比较算子：期望值为空或两侧不可比时判为不命中
     *
     * @param op       算子（gt/ge/lt/le）
     * @param actual   已归一化的实际值
     * @param expected 已归一化的期望值
     * @return 是否命中
     */
    private static boolean compareOp(String op, String actual, String expected) {
        if (expected == null) {
            return false;
        }
        //两侧均可转数值时按数值比较（覆盖日期型归一化后的字符串按字典序比较同样成立）
        BigDecimal left = BizValueKeys.toBigDecimal(actual);
        BigDecimal right = BizValueKeys.toBigDecimal(expected);
        int cmp = left != null && right != null ? left.compareTo(right) : actual.compareTo(expected);
        return switch (op) {
            case "gt" -> cmp > 0;
            case "ge" -> cmp >= 0;
            case "lt" -> cmp < 0;
            case "le" -> cmp <= 0;
            default -> false;
        };
    }

    /**
     * 区间算子：期望值必须是两元素集合/数组，闭区间
     *
     * @param actual      已归一化的实际值
     * @param expectedRaw 期望原始值
     * @param type        字段类型
     * @return 是否命中
     */
    private static boolean betweenOp(String actual, Object expectedRaw, String type) {
        var values = asCollection(expectedRaw);
        if (values == null || values.size() != 2) {
            log.warn("字段权限条件的 between 算子需要两元素值，判为不命中");
            return false;
        }
        var it = values.iterator();
        var low = normalizeForCompare(type, it.next());
        var high = normalizeForCompare(type, it.next());
        if (low == null || high == null) {
            return false;
        }
        return compareOp("ge", actual, low) && compareOp("le", actual, high);
    }

    /**
     * 期望值集合归一化（in/notIn 用）：逐项归一化并去空，非集合按单元素处理
     *
     * @param raw  期望原始值
     * @param type 字段类型
     * @return 归一化后的候选集；无有效元素时返回 null
     */
    private static Set<String> normalizeAll(Object raw, String type) {
        var values = asCollection(raw);
        if (values == null) {
            return null;
        }
        var set = new HashSet<String>();
        for (var v : values) {
            var key = normalizeForCompare(type, v);
            if (key != null) {
                set.add(key);
            }
        }
        return set.isEmpty() ? null : set;
    }

    /**
     * 比较专用的归一化：在审计 diff 的归一化之上补一层 BOOLEAN 宽松解析。
     * <p>{@link BizValueKeys#normalizedKey} 的数值分支先于布尔分支执行，
     * 于是 {@code normalizedKey("BOOLEAN", 1)} 得到 "1" 而 {@code normalizedKey("BOOLEAN", true)}
     * 得到 "true"，同一语义的两种存法会被判为不等。BOOLEAN 列在 MySQL 是 tinyint(1)、
     * Oracle/达梦是 number(1)，跨库读出的 Java 类型本就不一致（Boolean 与 BigDecimal），
     * 条件求值与字段权限的「值未变」判定都必须抹平这层差异。</p>
     * <p>注意：审计 diff 依赖 {@code normalizedKey} 的现有行为（要在日志里如实展示原值形态），
     * 不能改动它，因此补丁只加在本方法里，由比较方按需调用。</p>
     *
     * @param type  字段类型，可为 null
     * @param value 列值
     * @return 归一化后的对比键；等效于空时返回 null
     */
    public static String normalizeForCompare(String type, Object value) {
        if ("BOOLEAN".equals(type)) {
            var text = value == null ? null : BizValueKeys.valueKey(value).trim();
            if (text != null && !text.isEmpty()) {
                if ("1".equals(text) || "true".equalsIgnoreCase(text)) {
                    return "true";
                }
                if ("0".equals(text) || "false".equalsIgnoreCase(text)) {
                    return "false";
                }
            }
        }
        return BizValueKeys.normalizedKey(type, value);
    }

    /**
     * 期望值转集合：集合原样、数组转列表、单值包装为单元素列表、null 返回 null
     *
     * @param raw 期望原始值
     * @return 集合形式；raw 为 null 时返回 null
     */
    private static Collection<?> asCollection(Object raw) {
        if (raw instanceof Collection<?> c) {
            return c;
        }
        if (raw instanceof Object[] arr) {
            return Arrays.asList(arr);
        }
        return raw == null ? null : List.of(raw);
    }
}
