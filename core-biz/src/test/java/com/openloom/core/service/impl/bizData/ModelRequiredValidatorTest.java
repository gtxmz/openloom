package com.openloom.core.service.impl.bizData;

import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模型必填校验口径测试（纯逻辑，不依赖数据库与模型元数据缓存）。
 *
 * <p>钉住三件事：① 空值口径与 {@code BizValueKeys} 同源——null、空白串、空集合算空，数值 0 与布尔 false
 * 是合法值；② 系统列（id/单据号/审计列等）由服务端维护，不参与必填；③ 当前用户不可填写（隐藏/只读）
 * 的字段跳过校验并告警，避免流程死锁；明细行按 1 起始行号定位。</p>
 */
class ModelRequiredValidatorTest {

    @Test
    void blankValuesViolateRequiredField() {
        var fields = List.of(field("name", "名称", "TEXT", true));
        assertEquals(List.of("「名称」不能为空"), collectMain(fields, null));
        assertEquals(List.of("「名称」不能为空"), collectMain(fields, value("name", "")));
        assertEquals(List.of("「名称」不能为空"), collectMain(fields, value("name", "   ")));
        assertEquals(List.of("「名称」不能为空"), collectMain(fields, value("name", List.of())));
    }

    @Test
    void zeroAndFalseAreValidValues() {
        var integer = List.of(field("qty", "数量", "INTEGER", true));
        var bool = List.of(field("flag", "标记", "BOOLEAN", true));
        assertEquals(List.of(), collectMain(integer, value("qty", 0)));
        assertEquals(List.of(), collectMain(bool, value("flag", false)));
    }

    @Test
    void optionalFieldIsIgnored() {
        var fields = List.of(field("memo", "备注", "TEXT", false));
        assertEquals(List.of(), collectMain(fields, null));
    }

    @Test
    void systemColumnsAreIgnored() {
        var fields = List.of(
                field("bill_no", "单据号", "BILL_NO", true),
                field("create_by", "创建人", "ID", true));
        assertEquals(List.of(), collectMain(fields, null));
    }

    @Test
    void uneditableFieldIsSkipped() {
        var fields = List.of(field("secret", "密级", "TEXT", true));
        var violations = new ArrayList<String>();
        ModelRequiredValidator.collectMain(fields, null, Set.of("secret"), violations);
        assertEquals(List.of(), violations);
    }

    @Test
    void subRowsReportRowNumber() {
        var sub = new SysBizDataModelEntity();
        sub.setCode("detail");
        sub.setName("订单明细");
        var fields = subFields();
        var rows = new ArrayList<Map<String, Object>>();
        rows.add(value("amount", 10));
        rows.add(value("amount", " "));
        var violations = new ArrayList<String>();

        ModelRequiredValidator.collectSubRows(sub, fields, rows, null, violations);

        assertEquals(List.of("明细表「订单明细」第 2 行「金额」不能为空"), violations);
    }

    @Test
    void subUneditableColumnIsSkipped() {
        var sub = new SysBizDataModelEntity();
        sub.setCode("detail");
        sub.setName("订单明细");
        var rows = List.<Map<String, Object>>of(value("amount", ""));
        var violations = new ArrayList<String>();

        ModelRequiredValidator.collectSubRows(sub, subFields(), rows, Set.of("detail$amount"), violations);

        assertTrue(violations.isEmpty(), "隐藏/只读列不得拦截提交");
    }

    private static List<String> collectMain(List<SysBizDataModelFieldEntity> fields, Map<String, Object> data) {
        var violations = new ArrayList<String>();
        ModelRequiredValidator.collectMain(fields, data, null, violations);
        return violations;
    }

    private static List<SysBizDataModelFieldEntity> subFields() {
        return List.of(field("amount", "金额", "DECIMAL", true));
    }

    private static SysBizDataModelFieldEntity field(String key, String name, String type, boolean required) {
        var field = new SysBizDataModelFieldEntity();
        field.setFieldKey(key);
        field.setName(name);
        field.setType(type);
        field.setRequired(required);
        return field;
    }

    private static Map<String, Object> value(String key, Object value) {
        var map = new HashMap<String, Object>();
        map.put(key, value);
        return map;
    }
}
