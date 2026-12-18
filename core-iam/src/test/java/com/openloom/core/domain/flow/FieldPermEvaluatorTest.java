package com.openloom.core.domain.flow;

import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.flow.definition.FlowNodeProps.ConditionGroup;
import com.openloom.core.domain.flow.definition.FlowNodeProps.FieldPerm;
import com.openloom.core.domain.flow.definition.FlowNodeProps.FieldRule;
import lombok.Data;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.perm.FieldPermService;

/**
 * 字段权限求值器与前端实现的语义一致性测试。
 *
 * <p>用例来自 {@code src/test/resources/field-perm-cases.json}，该文件是前后端共享的<b>唯一真源</b>：
 * openloom-framework 的 {@code evaluate.test.ts} 与 {@code bizFormData.test.ts} 会复制它并校验 SHA-256，
 * 然后跑同一批断言。改这里的求值语义必须同步改前端，并补齐用例。</p>
 */
class FieldPermEvaluatorTest {
    /** 共享用例集在测试类路径下的位置 */
    private static final String FIXTURE = "/field-perm-cases.json";

    /**
     * 读取共享用例集
     *
     * @return 反序列化后的用例集
     */
    private static Fixture fixture() {
        try (var in = FieldPermEvaluatorTest.class.getResourceAsStream(FIXTURE)) {
            assertNotNull(in, "共享用例集 " + FIXTURE + " 不在测试类路径上");
            var json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return JsonUtils.deserialize(json, Fixture.class);
        } catch (IOException e) {
            throw new IllegalStateException("读取共享用例集失败", e);
        }
    }

    /**
     * 条件组用例流
     *
     * @return 参数化用例
     */
    static Stream<Arguments> conditionCases() {
        return fixture().getCases().stream().map(c ->
                Arguments.of(c.getId(), c.getDesc(), c.getTypes(), c.getCtx(), c.getGroup(), c.getRoleCodes(), c.isExpected()));
    }

    /**
     * 权限归约用例流
     *
     * @return 参数化用例
     */
    static Stream<Arguments> permCases() {
        return fixture().getPermCases().stream().map(c ->
                Arguments.of(c.getId(), c.getDesc(), c.getPerm(), c.getFieldKey(), c.getTypes(), c.getCtx(),
                        c.getRoleCodes(), c.getExpected()));
    }

    /**
     * 列权限用例流
     *
     * @return 参数化用例
     */
    static Stream<Arguments> columnPermCases() {
        return fixture().getColumnPermCases().stream().map(c ->
                Arguments.of(c.getId(), c.getDesc(), c.getPerm(), c.getTableKey(), c.getColumnKey(), c.getTypes(),
                        c.getCtx(), c.getRoleCodes(), c.getExpected()));
    }

    /**
     * 行权限用例流
     *
     * @return 参数化用例
     */
    static Stream<Arguments> rowPermCases() {
        return fixture().getRowPermCases().stream().map(c ->
                Arguments.of(c.getId(), c.getDesc(), c.getPerm(), c.getTableKey(), c.getTypes(), c.getCtx(),
                        c.getRoleCodes(), c.getExpected()));
    }

    /**
     * 脏值判定用例流
     *
     * @return 参数化用例
     */
    static Stream<Arguments> dirtyCases() {
        return fixture().getDirtyCases().stream().map(c ->
                Arguments.of(c.getId(), c.getDesc(), c.getType(), c.getBaseline(), c.getSubmitted(), c.isExpectedChanged()));
    }

    @ParameterizedTest(name = "[{0}] {1}")
    @MethodSource("conditionCases")
    void evalGroupMatchesSharedCases(String id, String desc, Map<String, String> types,
                                     Map<String, Object> ctx, ConditionGroup group,
                                     List<String> roleCodes, boolean expected) {
        assertEquals(expected, FieldPermEvaluator.evalGroup(group, ctx, types, roleCodes), "条件组用例 " + id);
    }

    @ParameterizedTest(name = "[{0}] {1}")
    @MethodSource("permCases")
    void resolveFieldMatchesSharedCases(String id, String desc, FieldPerm perm, String fieldKey,
                                        Map<String, String> types, Map<String, Object> ctx,
                                        List<String> roleCodes, String expected) {
        assertEquals(expected, FieldPermEvaluator.resolveField(perm, fieldKey, ctx, types, roleCodes), "权限归约用例 " + id);
    }

    @ParameterizedTest(name = "[{0}] {1}")
    @MethodSource("columnPermCases")
    void resolveColumnPermMatchesSharedCases(String id, String desc, FieldPerm perm, String tableKey, String columnKey,
                                             Map<String, String> types, Map<String, Object> ctx,
                                             List<String> roleCodes, String expected) {
        assertEquals(expected, FieldPermEvaluator.resolveColumnPerm(perm, tableKey, columnKey, ctx, types, roleCodes),
                "列权限用例 " + id);
    }

    @ParameterizedTest(name = "[{0}] {1}")
    @MethodSource("rowPermCases")
    void resolveRowPermMatchesSharedCases(String id, String desc, FieldPerm perm, String tableKey,
                                          Map<String, String> types, Map<String, Object> ctx,
                                          List<String> roleCodes, RowPermExpected expected) {
        var actual = FieldPermEvaluator.resolveRowPerm(perm, tableKey, ctx, types, roleCodes);
        assertEquals(expected.isCreate(), actual.create(), "行权限-create 用例 " + id);
        assertEquals(expected.isUpdate(), actual.update(), "行权限-update 用例 " + id);
        assertEquals(expected.isDelete(), actual.delete(), "行权限-delete 用例 " + id);
    }

    /**
     * 「字段相对基线是否变化」与前端 pickDirtyData 判定一致。
     *
     * <p>这条语义同时被两处依赖：{@code FieldPermService.unchanged}（只读字段值未变则不算越权）
     * 与前端脏字段载荷（只提交变化字段）。两端漂移会出现前端判脏、后端判越权，把合法提交拒掉。</p>
     */
    @ParameterizedTest(name = "[{0}] {1}")
    @MethodSource("dirtyCases")
    void changedJudgementMatchesSharedCases(String id, String desc, String type, Object baseline,
                                            Object submitted, boolean expectedChanged) {
        var actual = !Objects.equals(FieldPermEvaluator.normalizeForCompare(type, baseline),
                FieldPermEvaluator.normalizeForCompare(type, submitted));
        assertEquals(expectedChanged, actual, "脏值判定用例 " + id);
    }

    @Test
    void resolveEditableKeepsOnlyEditableFields() {
        var perm = new FieldPerm();
        perm.setMode(FieldPermEvaluator.MODE_READONLY);
        var rule = new FieldRule();
        rule.setFieldKey("remark");
        rule.setPerm(FieldPermEvaluator.PERM_EDITABLE);
        perm.setRules(List.of(rule));

        var editable = FieldPermEvaluator.resolveEditable(perm, List.of("amount", "remark", "sub_detail"), Map.of(), null);
        assertEquals(Set.of("remark"), editable);
    }

    @Test
    void resolveEditableIsEmptyWhenNothingIsEditable() {
        assertTrue(FieldPermEvaluator.resolveEditable(null, List.of("amount"), Map.of(), null).isEmpty());
        assertTrue(FieldPermEvaluator.resolveEditable(new FieldPerm(), null, Map.of(), null).isEmpty());
    }

    @Test
    void resolveEditableIncludesRequired() {
        var perm = new FieldPerm();
        perm.setMode(FieldPermEvaluator.MODE_READONLY);
        var rule = new FieldRule();
        rule.setFieldKey("remark");
        rule.setPerm(FieldPermEvaluator.PERM_REQUIRED);
        perm.setRules(List.of(rule));

        var editable = FieldPermEvaluator.resolveEditable(perm, List.of("remark", "amount"), Map.of(), null);
        assertEquals(Set.of("remark"), editable);
    }

    @Test
    void resolveEditableUsesRoleConditions() {
        var perm = new FieldPerm();
        perm.setMode(FieldPermEvaluator.MODE_READONLY);
        var rule = new FieldRule();
        rule.setFieldKey("amount");
        rule.setPerm(FieldPermEvaluator.PERM_EDITABLE);
        var roleItem = new com.openloom.core.domain.flow.definition.FlowNodeProps.RoleConditionItem();
        roleItem.setOperator("in");
        roleItem.setRoleCodes(List.of("10"));
        var when = new ConditionGroup();
        when.setRoleItems(List.of(roleItem));
        rule.setWhen(when);
        perm.setRules(List.of(rule));

        assertEquals(Set.of("amount"),
                FieldPermEvaluator.resolveEditable(perm, List.of("amount"), Map.of(), null, List.of("10")));
        assertTrue(FieldPermEvaluator.resolveEditable(perm, List.of("amount"), Map.of(), null, List.of("20")).isEmpty());
    }

    /**
     * 共享用例集（仅取测试需要的字段，version/description/semantics 由前端与文档消费）
     */
    @Data
    static class Fixture {
        private List<CaseItem> cases;
        private List<PermCaseItem> permCases;
        private List<ColumnPermCaseItem> columnPermCases;
        private List<RowPermCaseItem> rowPermCases;
        private List<DirtyCaseItem> dirtyCases;
    }

    /**
     * 条件组求值用例
     */
    @Data
    static class CaseItem {
        private String id;
        private String desc;
        private Map<String, String> types;
        private Map<String, Object> ctx;
        private ConditionGroup group;
        private List<String> roleCodes;
        private boolean expected;
    }

    /**
     * 权限归约用例
     */
    @Data
    static class PermCaseItem {
        private String id;
        private String desc;
        private FieldPerm perm;
        private String fieldKey;
        private Map<String, String> types;
        private Map<String, Object> ctx;
        private List<String> roleCodes;
        private String expected;
    }

    /**
     * 列权限用例
     */
    @Data
    static class ColumnPermCaseItem {
        private String id;
        private String desc;
        private FieldPerm perm;
        private String tableKey;
        private String columnKey;
        private Map<String, String> types;
        private Map<String, Object> ctx;
        private List<String> roleCodes;
        private String expected;
    }

    /**
     * 行权限用例
     */
    @Data
    static class RowPermCaseItem {
        private String id;
        private String desc;
        private FieldPerm perm;
        private String tableKey;
        private Map<String, String> types;
        private Map<String, Object> ctx;
        private List<String> roleCodes;
        private RowPermExpected expected;
    }

    /**
     * 行权限期望值
     */
    @Data
    static class RowPermExpected {
        private boolean create;
        private boolean update;
        private boolean delete;
    }

    /**
     * 脏值判定用例（字段相对基线是否变化）
     */
    @Data
    static class DirtyCaseItem {
        private String id;
        private String desc;
        private String fieldKey;
        private String type;
        private Object baseline;
        private Object submitted;
        private boolean expectedChanged;
    }
}
