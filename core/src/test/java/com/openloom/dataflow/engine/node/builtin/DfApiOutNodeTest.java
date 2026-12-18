package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.DfNodeSpec;
import com.openloom.dataflow.engine.SchemaRuleValidator;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.engine.node.PropertyField;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接口输出节点测试：输出配置解析（模式/字段/变量/上限）、VARS 模式必填校验、属性表显示条件与场景声明。
 */
class DfApiOutNodeTest {

    private final DfApiOutNode node = new DfApiOutNode();

    @Test
    void defaultsToDataModeWithMaxRows() {
        var config = DfApiOutNode.readConfig(null);
        assertEquals(DfApiOutNode.MODE_DATA, config.mode());
        assertEquals(DfApiOutNode.DEFAULT_MAX_ROWS, config.maxRows());
        assertTrue(config.fields().isEmpty());
        assertTrue(config.vars().isEmpty());
    }

    @Test
    void varsModeAcceptsJsonArrayText() {
        var config = DfApiOutNode.readConfig(Map.of("mode", "vars", "vars", "[\"total\",\"count\"]"));
        assertEquals(DfApiOutNode.MODE_VARS, config.mode());
        assertEquals(List.of("total", "count"), config.vars());
    }

    @Test
    void fieldsModeAcceptsList() {
        var config = DfApiOutNode.readConfig(Map.of("mode", "DATA", "fields", List.of("id", "name")));
        assertEquals(List.of("id", "name"), config.fields());
    }

    @Test
    void unsupportedModeRejected() {
        assertThrows(BusinessException.class, () -> DfApiOutNode.readConfig(Map.of("mode", "STREAM")));
    }

    @Test
    void maxRowsNumberAndTextAccepted() {
        assertEquals(50, DfApiOutNode.readConfig(Map.of("maxRows", 50)).maxRows());
        assertEquals(20, DfApiOutNode.readConfig(Map.of("maxRows", " 20 ")).maxRows());
    }

    @Test
    void zeroOrNegativeMaxRowsMeansUnlimited() {
        assertThrows(BusinessException.class, () -> DfApiOutNode.readConfig(Map.of("maxRows", "abc")));
        assertEquals(0, DfApiOutNode.readConfig(Map.of("maxRows", 0)).maxRows());
        assertEquals(-3, DfApiOutNode.readConfig(Map.of("maxRows", -3)).maxRows());
    }

    @Test
    void varsModeWithoutVarsRejectedBySchemaRules() {
        var validator = new SchemaRuleValidator();
        assertThrows(BusinessException.class, () -> validator.validate(spec(Map.of("mode", "VARS")), node));
        assertDoesNotThrow(() -> validator.validate(
                spec(Map.of("mode", "VARS", "vars", "[\"total\"]")), node));
        assertDoesNotThrow(() -> validator.validate(spec(Map.of("mode", "DATA")), node));
    }

    private static DfNodeSpec spec(Map<String, Object> properties) {
        var spec = new DfNodeSpec();
        spec.setId("n1");
        spec.setName("接口输出");
        spec.setProperties(new LinkedHashMap<>(properties));
        return spec;
    }

    @Test
    void propertySchemaHidesFieldsByMode() {
        Map<String, PropertyField> fields = node.propertySchema().stream()
                .collect(Collectors.toMap(PropertyField::name, field -> field));
        assertTrue(fields.get("mode").required());
        assertEquals("mode == 'DATA'", fields.get("fields").visibleWhen());
        assertEquals("column-list", fields.get("fields").type());
        assertEquals("var-list", fields.get("vars").type());
        assertTrue(fields.get("vars").required());
        assertEquals("mode == 'VARS'", fields.get("vars").visibleWhen());
        assertEquals("mode == 'DATA'", fields.get("maxRows").visibleWhen());
    }

    @Test
    void onlyAvailableInApiSceneAndSinkArity() {
        assertEquals(Set.of(NodeScene.API), node.scenes());
        assertEquals(1, node.inputArity());
        assertEquals(0, node.outputArity());
    }
}
