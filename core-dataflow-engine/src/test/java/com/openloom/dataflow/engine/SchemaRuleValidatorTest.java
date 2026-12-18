package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.node.FieldRule;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 属性 schema 规则执行器测试：金标用例（与前端 fixtures 同一份文件）逐条执行，
 * 覆盖必填、显隐、默认值回退、八类字段规则与控件类型校验；并验证引擎在 buildPlan 阶段先行执行 schema 规则。
 *
 * @since 0.0.1
 */
class SchemaRuleValidatorTest {

    private final SchemaRuleValidator validator = new SchemaRuleValidator();

    @Test
    void goldenCasesMatchDeclaredExpectations() throws IOException {
        Map<String, Object> root = loadCases();
        String nodeName = String.valueOf(root.getOrDefault("nodeName", "测试节点"));
        List<Object> cases = asList(root.get("cases"));
        assertFalse(cases.isEmpty(), "金标用例不能为空");
        for (Object raw : cases) {
            Map<String, Object> item = asMap(raw);
            String name = String.valueOf(item.get("name"));
            DfNodeSpec node = new DfNodeSpec();
            node.setId("n1");
            node.setName(nodeName);
            node.setProperties(asMap(item.get("properties")));
            NodeHandler handler = handlerOf(schemaOf(asList(item.get("schema"))));
            Map<String, Object> expect = asMap(item.get("expect"));
            if (Boolean.TRUE.equals(expect.get("ok"))) {
                assertDoesNotThrow(() -> validator.validate(node, handler), name);
            } else {
                BusinessException error = assertThrows(BusinessException.class,
                        () -> validator.validate(node, handler), name);
                assertEquals(expect.get("message"), error.getMessage(), name);
            }
        }
    }

    @Test
    void engineRunsSchemaRulesDuringValidate() {
        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(new RequiredNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", validator);
        var definition = new DfDefinition();
        var node = new DfNodeSpec();
        node.setId("n1");
        node.setType("builtin:testRequired");
        node.setName("必填测试");
        definition.getNodes().add(node);

        BusinessException error = assertThrows(BusinessException.class, () -> engine.validate(definition));
        assertEquals("节点「必填测试」缺少必填配置：目标地址", error.getMessage());
    }

    @Test
    void assigneeListControlValidatesRecipientsObject() {
        var handler = handlerOf(List.of(new PropertyField("recipients", "接收人", "assignee-list",
                true, List.of(), null, null, null)));
        assertDoesNotThrow(() -> validator.validate(
                node(Map.of("recipients", Map.of("matchMode", "OR", "users", List.of(1)))), handler));
        var badMode = assertThrows(BusinessException.class, () -> validator.validate(
                node(Map.of("recipients", Map.of("matchMode", "XOR", "users", List.of(1)))), handler));
        assertTrue(badMode.getMsg().contains("OR/AND"));
        var notObject = assertThrows(BusinessException.class, () -> validator.validate(
                node(Map.of("recipients", List.of(1))), handler));
        assertTrue(notObject.getMsg().contains("必须是对象"));
        var nestedMap = assertThrows(BusinessException.class, () -> validator.validate(
                node(Map.of("recipients", Map.of("users", Map.of("id", 1)))), handler));
        assertTrue(nestedMap.getMsg().contains("必须为标识清单"));
    }

    @Test
    void channelSelectControlRequiresChannelId() {
        var handler = handlerOf(List.of(new PropertyField("channelId", "发送渠道", "channel-select",
                true, List.of(), null, null, null)));
        assertDoesNotThrow(() -> validator.validate(node(Map.of("channelId", Map.of("channelId", 1))), handler));
        var error = assertThrows(BusinessException.class,
                () -> validator.validate(node(Map.of("channelId", Map.of("name", "测试渠道"))), handler));
        assertTrue(error.getMsg().contains("缺少 channelId"));
    }

    @Test
    void subflowControlRequiresNonEmptyNodes() {
        var handler = handlerOf(List.of(new PropertyField("subFlow", "内部流程", "subflow",
                true, List.of(), null, null, null)));
        assertDoesNotThrow(() -> validator.validate(node(Map.of("subFlow",
                Map.of("nodes", List.of(Map.of("id", "n1", "type", "builtin:dbRead"))))), handler));
        var emptyNodes = assertThrows(BusinessException.class,
                () -> validator.validate(node(Map.of("subFlow", Map.of("nodes", List.of()))), handler));
        assertTrue(emptyNodes.getMsg().contains("为空"));
    }

    @Test
    void subflowControlAcceptsDefinitionObject() {
        var handler = handlerOf(List.of(new PropertyField("subFlow", "内部流程", "subflow",
                true, List.of(), null, null, null)));
        var subsection = new DfDefinition();
        var inner = new DfNodeSpec();
        inner.setId("n1");
        inner.setType("builtin:dbRead");
        subsection.getNodes().add(inner);
        assertDoesNotThrow(() -> validator.validate(node(Map.of("subFlow", subsection)), handler));
    }

    private static DfNodeSpec node(Map<String, Object> properties) {
        var node = new DfNodeSpec();
        node.setId("n1");
        node.setName("测试节点");
        node.setProperties(new LinkedHashMap<>(properties));
        return node;
    }

    /**
     * 读取金标用例资源（与前端 fixtures/dataflow/property-rules-cases.json 内容需保持一致）
     *
     * @return 用例根对象
     * @throws IOException 读取失败时
     */
    private static Map<String, Object> loadCases() throws IOException {
        try (InputStream input = SchemaRuleValidatorTest.class.getResourceAsStream(
                "/dataflow/property-rules-cases.json")) {
            assertNotNull(input, "缺少金标用例资源 /dataflow/property-rules-cases.json");
            return JsonUtils.deserialize(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /**
     * 由用例字段清单构造属性 schema
     *
     * @param rawFields 用例字段描述
     * @return 属性 schema
     */
    private static List<PropertyField> schemaOf(List<Object> rawFields) {
        List<PropertyField> fields = new ArrayList<>();
        for (Object raw : rawFields) {
            Map<String, Object> field = asMap(raw);
            List<FieldRule> rules = new ArrayList<>();
            for (Object rawRule : asList(field.get("rules"))) {
                Map<String, Object> rule = asMap(rawRule);
                rules.add(new FieldRule(
                        FieldRule.Kind.valueOf(String.valueOf(rule.get("kind"))),
                        text(rule.get("pattern")),
                        text(rule.get("equalsValue")),
                        number(rule.get("min")),
                        number(rule.get("max")),
                        text(rule.get("itemField")),
                        asList(rule.get("values")).stream().map(String::valueOf).toList(),
                        text(rule.get("otherField")),
                        text(rule.get("typeField")),
                        text(rule.get("message"))));
            }
            fields.add(new PropertyField(
                    text(field.get("name")), text(field.get("label")), text(field.get("type")),
                    Boolean.TRUE.equals(field.get("required")), List.of(), field.get("defaultValue"),
                    text(field.get("placeholder")), text(field.get("help")), text(field.get("note")),
                    text(field.get("visibleWhen")), text(field.get("columnSource")), rules));
        }
        return fields;
    }

    /**
     * 以字段清单构造最小节点处理器
     *
     * @param schema 属性 schema
     * @return 节点处理器
     */
    private static NodeHandler handlerOf(List<PropertyField> schema) {
        return new NodeHandler() {
            @Override
            public String type() {
                return "builtin:testSchema";
            }

            @Override
            public int inputArity() {
                return 0;
            }

            @Override
            public int outputArity() {
                return 0;
            }

            @Override
            public List<PropertyField> propertySchema() {
                return schema;
            }

            @Override
            public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
                return new DataSet[0];
            }
        };
    }

    private static List<Object> asList(Object value) {
        if (value instanceof Collection<?> collection) {
            return new ArrayList<>(collection);
        }
        return List.of();
    }

    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, itemValue) -> copy.put(String.valueOf(key), itemValue));
            return copy;
        }
        return Map.of();
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : null;
    }

    /**
     * 带必填属性的测试节点（验证引擎接入）
     */
    private static final class RequiredNode implements NodeHandler {

        @Override
        public String type() {
            return "builtin:testRequired";
        }

        @Override
        public int inputArity() {
            return 0;
        }

        @Override
        public int outputArity() {
            return 0;
        }

        @Override
        public List<PropertyField> propertySchema() {
            return List.of(new PropertyField("url", "目标地址", "string", true, List.of(), null, null, null));
        }

        @Override
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
            return new DataSet[0];
        }
    }
}
