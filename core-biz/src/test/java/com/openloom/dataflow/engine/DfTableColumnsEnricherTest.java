package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.dataflow.engine.DfTableColumnsEnricher;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 列结构富化器测试：空输入、非法 JSON、非目标节点（手写 SQL / 自动建表）不动 tableColumns 属性、
 * 未选表节点计入缺快照清单、循环容器内部流程文本损坏计入失败清单。
 * <p>自动建表节点的「继承唯一上游选表读取」按图结构断言：</p>
 * <ul>
 *   <li>唯一上游选表读取（可穿过 filter/mapping/script 等中间节点，菱形重复路径按节点去重）→ 触发继承；</li>
 *   <li>无上游读取 / 多源读取 / 上游为手写 SQL / 上游未选表 → 清除旧继承属性，且不记继承失败；</li>
 *   <li>循环容器内部流程（对象与 JSON 文本两种形态）同样参与继承。</li>
 * </ul>
 * <p>单元测试不启动 Solon 容器、不注册数据源，{@code DynamicTableFacade.importTableSpec} 在解析数据源时
 * 必然失败，因此「已定位到唯一上游」的可观测结果是「继承失败记入 failures + 旧继承属性原样保留（不产出半份结构）」。
 * 继承得到的列（名称/类型/长度/非空/主键/注释）与索引（剔除主键索引）的真实内容依赖运行侧数据源，
 * 由集成验证覆盖，本类不臆造。</p>
 */
class DfTableColumnsEnricherTest {
    /**
     * 旧继承属性片段（模拟上游曾被固化过、上游变化后需清除或读取失败时需保留）
     */
    private static final String STALE_INHERITED =
            "\"createColumns\":[{\"name\":\"STALE_COL\",\"kind\":\"INT\",\"notNull\":false,\"primaryKey\":false}],"
                    + "\"createIndexes\":[{\"name\":\"idx_stale\",\"unique\":false,\"columns\":[\"STALE_COL\"]}],"
                    + "\"sourceTableRef\":{\"dsRef\":\"\",\"catalog\":null,\"schema\":\"public\",\"table\":\"stale_table\"}";

    @Test
    void emptyInputReturnedAsIs() {
        var result = DfTableColumnsEnricher.enrich("");
        assertEquals("", result.flowJson());
        assertTrue(result.failures().isEmpty());
        assertTrue(result.missingNodes().isEmpty());
    }

    @Test
    void invalidJsonRejected() {
        assertThrows(BusinessException.class, () -> DfTableColumnsEnricher.enrich("{bad json"));
    }

    @Test
    void sqlModeLeavesPropertiesUntouched() {
        var flow = "{\"nodes\":[{\"id\":\"n1\",\"type\":\"builtin:dbRead\",\"name\":\"查询\","
                + "\"properties\":{\"mode\":\"SQL\",\"sql\":\"select 1\"}}],\"edges\":[]}";
        var result = DfTableColumnsEnricher.enrich(flow);
        assertTrue(result.failures().isEmpty());
        assertTrue(result.missingNodes().isEmpty());
        assertFalse(result.flowJson().contains(DfTableColumnsEnricher.PROP_TABLE_COLUMNS));
    }

    @Test
    void createModeWriteWithoutUpstreamReadLeavesPropertiesUntouched() {
        // 自动建表节点自身不固化 tableColumns；无上游选表读取时不继承（0 个上游的语义保持不变）
        var flow = "{\"nodes\":[{\"id\":\"w1\",\"type\":\"builtin:dbWrite\",\"name\":\"写入\","
                + "\"properties\":{\"tableMode\":\"CREATE\",\"targetTable\":\"t_new\"}}],\"edges\":[]}";
        var result = DfTableColumnsEnricher.enrich(flow);
        assertTrue(result.failures().isEmpty());
        assertTrue(result.missingNodes().isEmpty());
        assertFalse(result.flowJson().contains(DfTableColumnsEnricher.PROP_TABLE_COLUMNS));
        assertFalse(result.flowJson().contains(DfTableColumnsEnricher.PROP_CREATE_COLUMNS));
    }

    @Test
    void createModeWriteClearsStaleInheritedPropsWhenNoUpstreamRead() {
        // 上游只是常量节点：旧继承属性必须清除，且不记继承失败（下游改图后不得残留上次的结构）
        var flow = """
                {"nodes":[
                  {"id":"c1","type":"builtin:const","name":"常量","properties":{"rows":[]}},
                  {"id":"w1","type":"builtin:dbWrite","name":"写入新表",
                   "properties":{"tableMode":"CREATE","targetTable":"t_new",%s}}
                ],"edges":[{"source":"c1","target":"w1"}]}""".formatted(STALE_INHERITED);
        var result = DfTableColumnsEnricher.enrich(flow);

        assertTrue(result.failures().isEmpty(), "无上游读取不应产生失败: " + result.failures());
        assertInheritedCleared(propertiesOf(result.flowJson(), "w1"));
    }

    @Test
    void createModeWriteInheritsThroughIntermediateNodes() {
        // 读取 → 过滤 → 脚本 → 自动建表写入：穿过中间节点仍能定位唯一上游选表读取
        var flow = """
                {"nodes":[
                  {"id":"r1","type":"builtin:dbRead","name":"读取用户",
                   "properties":{"mode":"TABLE","dsRef":"","tableRef":{"schema":"public","table":"t_user"}}},
                  {"id":"f1","type":"builtin:filter","name":"过滤","properties":{"expr":"id > 0"}},
                  {"id":"s1","type":"builtin:script","name":"脚本","properties":{"code":"return rows;"}},
                  {"id":"w1","type":"builtin:dbWrite","name":"写入新表",
                   "properties":{"tableMode":"CREATE","targetTable":"t_user_copy",%s}}
                ],"edges":[
                  {"source":"r1","target":"f1"},
                  {"source":"f1","target":"s1"},
                  {"source":"s1","target":"w1"}
                ]}""".formatted(STALE_INHERITED);
        var result = DfTableColumnsEnricher.enrich(flow);

        // 无数据源环境下 importTableSpec 必然失败：唯一上游已被定位并尝试继承 → 记失败、旧属性保留（不半份覆盖）
        assertTrue(hasInheritFailure(result.failures()), "应记录继承失败: " + result.failures());
        assertInheritedKept(propertiesOf(result.flowJson(), "w1"));
    }

    @Test
    void createModeWriteCountsSameReadOnceInDiamond() {
        // 菱形：同一读取经 filter 与 mapping 两条路径汇合到写入节点，按节点 id 去重后仍是「唯一上游」
        var flow = """
                {"nodes":[
                  {"id":"r1","type":"builtin:dbRead","name":"读取用户",
                   "properties":{"mode":"TABLE","dsRef":"","tableRef":{"table":"t_user"}}},
                  {"id":"f1","type":"builtin:filter","name":"过滤","properties":{"expr":"id > 0"}},
                  {"id":"m1","type":"builtin:mapping","name":"映射","properties":{}},
                  {"id":"w1","type":"builtin:dbWrite","name":"写入新表",
                   "properties":{"tableMode":"CREATE","targetTable":"t_user_copy",%s}}
                ],"edges":[
                  {"source":"r1","target":"f1"},
                  {"source":"r1","target":"m1"},
                  {"source":"f1","target":"w1"},
                  {"source":"m1","target":"w1"}
                ]}""".formatted(STALE_INHERITED);
        var result = DfTableColumnsEnricher.enrich(flow);

        assertTrue(hasInheritFailure(result.failures()), "同一读取去重后应尝试继承: " + result.failures());
        assertInheritedKept(propertiesOf(result.flowJson(), "w1"));
    }

    @Test
    void createModeWriteClearedWhenMultipleUpstreamReads() {
        // 多源（两个选表读取 join）：按上游列结构建表，不继承单表约束与索引，且不记继承失败
        var flow = """
                {"nodes":[
                  {"id":"r1","type":"builtin:dbRead","name":"读取用户",
                   "properties":{"mode":"TABLE","dsRef":"","tableRef":{"table":"t_user"}}},
                  {"id":"r2","type":"builtin:dbRead","name":"读取订单",
                   "properties":{"mode":"TABLE","dsRef":"","tableRef":{"table":"t_order"}}},
                  {"id":"j1","type":"builtin:join","name":"关联","properties":{}},
                  {"id":"w1","type":"builtin:dbWrite","name":"写入新表",
                   "properties":{"tableMode":"CREATE","targetTable":"t_user_order",%s}}
                ],"edges":[
                  {"source":"r1","target":"j1"},
                  {"source":"r2","target":"j1"},
                  {"source":"j1","target":"w1"}
                ]}""".formatted(STALE_INHERITED);
        var result = DfTableColumnsEnricher.enrich(flow);

        assertFalse(hasInheritFailure(result.failures()), "多源不应产生继承失败: " + result.failures());
        assertInheritedCleared(propertiesOf(result.flowJson(), "w1"));
    }

    @Test
    void createModeWriteIgnoresSqlModeReadUpstream() {
        // 上游是手写 SQL 读取：不是「选表读取」，不继承且清除旧属性（其自身也不产生失败）
        var flow = """
                {"nodes":[
                  {"id":"r1","type":"builtin:dbRead","name":"查询",
                   "properties":{"mode":"SQL","sql":"select * from t_user"}},
                  {"id":"f1","type":"builtin:filter","name":"过滤","properties":{"expr":"1=1"}},
                  {"id":"w1","type":"builtin:dbWrite","name":"写入新表",
                   "properties":{"tableMode":"CREATE","targetTable":"t_new",%s}}
                ],"edges":[
                  {"source":"r1","target":"f1"},
                  {"source":"f1","target":"w1"}
                ]}""".formatted(STALE_INHERITED);
        var result = DfTableColumnsEnricher.enrich(flow);

        assertTrue(result.failures().isEmpty(), "手写 SQL 上游不应产生失败: " + result.failures());
        assertInheritedCleared(propertiesOf(result.flowJson(), "w1"));
    }

    @Test
    void createModeWriteClearedWhenUpstreamReadHasNoTable() {
        // 上游是选表读取但未选表（tableRef 空）：不构成可继承的源，清除旧属性
        var flow = """
                {"nodes":[
                  {"id":"r1","type":"builtin:dbRead","name":"读取用户","properties":{"mode":"TABLE","dsRef":""}},
                  {"id":"w1","type":"builtin:dbWrite","name":"写入新表",
                   "properties":{"tableMode":"CREATE","targetTable":"t_new",%s}}
                ],"edges":[{"source":"r1","target":"w1"}]}""".formatted(STALE_INHERITED);
        var result = DfTableColumnsEnricher.enrich(flow);

        assertTrue(result.failures().isEmpty(), "未选表的读取不记失败: " + result.failures());
        assertEquals(List.of("读取用户"), result.missingNodes());
        assertInheritedCleared(propertiesOf(result.flowJson(), "w1"));
    }

    @Test
    void subFlowCreateWriteInheritsUpstreamRead() {
        // 循环容器内部流程（对象形态）：容器内的选表读取 → 容器内的自动建表写入同样继承
        var flow = """
                {"nodes":[
                  {"id":"l1","type":"builtin:loop","name":"循环","properties":{"subFlow":{
                     "nodes":[
                       {"id":"r1","type":"builtin:dbRead","name":"读取用户",
                        "properties":{"mode":"TABLE","dsRef":"","tableRef":{"table":"t_user"}}},
                       {"id":"w1","type":"builtin:dbWrite","name":"写入新表",
                        "properties":{"tableMode":"CREATE","targetTable":"t_user_copy",%s}}
                     ],
                     "edges":[{"source":"r1","target":"w1"}]}}}
                ],"edges":[]}""".formatted(STALE_INHERITED);
        var result = DfTableColumnsEnricher.enrich(flow);

        assertTrue(hasInheritFailure(result.failures()), "子流程内应记录继承失败: " + result.failures());
        assertInheritedKept(subFlowPropertiesOf(result.flowJson(), "l1", "w1"));
    }

    @Test
    void subFlowTextCreateWriteInheritsUpstreamRead() {
        // 循环容器内部流程（JSON 文本形态）：内部图同样参与继承，且写回仍为文本
        var subFlow = Map.of(
                "nodes", List.of(
                        Map.of("id", "r1", "type", "builtin:dbRead", "name", "读取用户",
                                "properties", Map.of("mode", "TABLE", "dsRef", "",
                                        "tableRef", Map.of("table", "t_user"))),
                        Map.of("id", "w1", "type", "builtin:dbWrite", "name", "写入新表",
                                "properties", Map.of("tableMode", "CREATE", "targetTable", "t_user_copy",
                                        "createColumns", List.of(Map.of("name", "STALE_COL")),
                                        "createIndexes", List.of(Map.of("name", "idx_stale", "unique", false,
                                                "columns", List.of("STALE_COL"))),
                                        "sourceTableRef", Map.of("dsRef", "", "schema", "public",
                                                "table", "stale_table")))),
                "edges", List.of(Map.of("source", "r1", "target", "w1")));
        var flow = JsonUtils.serialize(Map.of(
                "nodes", List.of(Map.of("id", "l1", "type", "builtin:loop", "name", "循环",
                        "properties", Map.of("subFlow", JsonUtils.serialize(subFlow)))),
                "edges", List.of()));
        var result = DfTableColumnsEnricher.enrich(flow);

        assertTrue(hasInheritFailure(result.failures()), "文本子流程内应记录继承失败: " + result.failures());
        var containerProps = propertiesOf(result.flowJson(), "l1");
        // 文本形态写回后仍是 JSON 文本（首个字符为 {）
        var text = String.valueOf(containerProps.get("subFlow"));
        assertTrue(text.startsWith("{"), "子流程应写回为 JSON 文本: " + text);
        Map<String, Object> subDefinition = JsonUtils.deserialize(text);
        assertInheritedKept(nodeProperties(subDefinition, "w1"));
    }

    @Test
    void tableModeReadWithoutTableReportedAsMissingNode() {
        var flow = "{\"nodes\":[{\"id\":\"r1\",\"type\":\"builtin:dbRead\",\"name\":\"读取用户\","
                + "\"properties\":{\"mode\":\"TABLE\"}}],\"edges\":[]}";
        var result = DfTableColumnsEnricher.enrich(flow);
        assertEquals(List.of("读取用户"), result.missingNodes());
    }

    @Test
    void invalidSubFlowTextReportedAsFailure() {
        var flow = "{\"nodes\":[{\"id\":\"l1\",\"type\":\"builtin:loop\",\"name\":\"循环\","
                + "\"properties\":{\"subFlow\":\"{broken\"}}],\"edges\":[]}";
        var result = DfTableColumnsEnricher.enrich(flow);
        assertFalse(result.failures().isEmpty());
    }

    @Test
    void nodePropertiesEnrichedInPlaceForPreview() {
        var properties = new java.util.LinkedHashMap<String, Object>();
        properties.put("mode", "TABLE");
        var result = DfTableColumnsEnricher.enrichNodeProperties("builtin:dbRead", "预览节点", properties);
        assertEquals(List.of("预览节点"), result.missingNodes());
        assertFalse(properties.containsKey(DfTableColumnsEnricher.PROP_TABLE_COLUMNS));
    }

    /**
     * 是否出现「继承上游表结构失败」明细（区别于读取节点自身固化快照的失败）
     *
     * @param failures 失败清单
     * @return 存在返回 true
     */
    private static boolean hasInheritFailure(List<String> failures) {
        return failures.stream().anyMatch(item -> item.contains("继承上游表结构失败"));
    }

    /**
     * 断言旧继承属性原样保留（读取失败时不得清空或覆盖）
     *
     * @param properties 节点配置
     */
    private static void assertInheritedKept(Map<String, Object> properties) {
        assertEquals(List.of("STALE_COL"), inheritedColumnNames(properties), "旧列结构应保留");
        assertTrue(properties.containsKey(DfTableColumnsEnricher.PROP_CREATE_INDEXES), "旧索引应保留");
        assertEquals("stale_table",
                ((Map<?, ?>) properties.get(DfTableColumnsEnricher.PROP_SOURCE_TABLE_REF)).get("table"),
                "旧源表定位应保留");
    }

    /**
     * 断言继承属性已清除
     *
     * @param properties 节点配置
     */
    private static void assertInheritedCleared(Map<String, Object> properties) {
        assertFalse(properties.containsKey(DfTableColumnsEnricher.PROP_CREATE_COLUMNS), "列结构继承属性应清除");
        assertFalse(properties.containsKey(DfTableColumnsEnricher.PROP_CREATE_INDEXES), "索引继承属性应清除");
        assertFalse(properties.containsKey(DfTableColumnsEnricher.PROP_SOURCE_TABLE_REF), "源表定位继承属性应清除");
    }

    /**
     * 读取继承列名清单
     *
     * @param properties 节点配置
     * @return 列名清单（未继承时为空）
     */
    @SuppressWarnings("unchecked")
    private static List<String> inheritedColumnNames(Map<String, Object> properties) {
        if (!(properties.get(DfTableColumnsEnricher.PROP_CREATE_COLUMNS) instanceof List<?> columns)) {
            return List.of();
        }
        return columns.stream()
                .map(item -> String.valueOf(((Map<String, Object>) item).get("name")))
                .toList();
    }

    /**
     * 解析富化后的定义并取节点配置
     *
     * @param flowJson 富化后的定义 JSON
     * @param nodeId   节点 id
     * @return 节点配置
     */
    private static Map<String, Object> propertiesOf(String flowJson, String nodeId) {
        Map<String, Object> definition = JsonUtils.deserialize(flowJson);
        return nodeProperties(definition, nodeId);
    }

    /**
     * 取循环容器内部流程（对象形态）中节点配置
     *
     * @param flowJson    富化后的定义 JSON
     * @param containerId 容器节点 id
     * @param subNodeId   内部节点 id
     * @return 内部节点配置
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> subFlowPropertiesOf(String flowJson, String containerId, String subNodeId) {
        var containerProps = propertiesOf(flowJson, containerId);
        return nodeProperties((Map<String, Object>) containerProps.get("subFlow"), subNodeId);
    }

    /**
     * 在定义树中按 id 取节点配置
     *
     * @param definition 定义树
     * @param nodeId     节点 id
     * @return 节点配置
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> nodeProperties(Map<String, Object> definition, String nodeId) {
        for (Object item : (List<?>) definition.get("nodes")) {
            var node = (Map<String, Object>) item;
            if (nodeId.equals(node.get("id"))) {
                return (Map<String, Object>) node.get("properties");
            }
        }
        throw new AssertionError("定义中不存在节点: " + nodeId);
    }
}
