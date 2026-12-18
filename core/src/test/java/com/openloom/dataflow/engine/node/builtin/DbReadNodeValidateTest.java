package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.dataflow.engine.node.builtin.DbReadNode;
import com.openloom.core.dataflow.engine.DbReadSqlBuilder;
import com.openloom.dataflow.engine.DfNodeSpec;
import com.openloom.dataflow.engine.SchemaRuleValidator;
import com.openloom.dataflow.engine.node.PropertyField;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 数据库查询节点测试：配置校验委托（选表/手写 SQL 两分支）、节点可预览声明与属性表按读取方式显隐。
 */
class DbReadNodeValidateTest {

    private final DbReadNode node = new DbReadNode();

    @Test
    void schemaRulesCoverRequiredAndVisibility() {
        var validator = new SchemaRuleValidator();
        assertThrows(BusinessException.class,
                () -> validator.validate(spec(Map.of("dsRef", "main", "mode", "TABLE")), node));
        assertDoesNotThrow(() -> validator.validate(
                spec(Map.of("dsRef", "main", "sql", "select * from t_user")), node));
        assertDoesNotThrow(() -> validator.validate(spec(Map.of("dsRef", "main", "mode", "TABLE",
                "tableRef", Map.of("table", "t_user"), "where", "status = 1")), node));
    }

    private static DfNodeSpec spec(Map<String, Object> properties) {
        var spec = new DfNodeSpec();
        spec.setId("n1");
        spec.setName("数据库查询");
        spec.setProperties(new LinkedHashMap<>(properties));
        return spec;
    }

    @Test
    void previewableAndArity() {
        assertTrue(node.previewable());
        assertEquals(0, node.inputArity());
        assertEquals(1, node.outputArity());
    }

    @Test
    void propertySchemaSwitchesByMode() {
        Map<String, PropertyField> fields = node.propertySchema().stream()
                .collect(Collectors.toMap(PropertyField::name, field -> field));
        assertEquals(DbReadSqlBuilder.MODE_SQL, fields.get("mode").defaultValue());
        assertTrue(fields.get("dsRef").required());
        assertEquals("mode == 'TABLE'", fields.get("tableRef").visibleWhen());
        assertEquals("mode == 'TABLE'", fields.get("columns").visibleWhen());
        assertEquals("mode == 'TABLE'", fields.get("where").visibleWhen());
        assertEquals("mode == 'SQL'", fields.get("sql").visibleWhen());
        assertEquals("mode == 'SQL'", fields.get("timeoutSeconds").visibleWhen());
    }
}
