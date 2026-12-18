package com.openloom.dataflow.engine;

import com.openloom.core.dataflow.engine.node.builtin.ApiWriteNode;
import com.openloom.core.dataflow.engine.node.builtin.DbWriteNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写入串行警告测试：同表/同主机给出排队提示、目标含动态变量提示与所有写入串行、无冲突时不产生警告。
 *
 * @since 0.0.1
 */
class DefinitionValidatorWriteMutexTest {

    @Test
    void sameTableWritesWarn() {
        // 数据源与表大小写不同也视为同一目标（表名统一小写比较）
        var warnings = validator().writeMutexWarnings(definition(
                dbWrite("w1", "", "t_order"), dbWrite("w2", "", "T_ORDER")));

        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().contains("同一张表"));
        assertTrue(warnings.getFirst().contains("排队串行"));
        assertTrue(warnings.getFirst().contains("t_order"));
    }

    @Test
    void sameHostApiWritesWarn() {
        var warnings = validator().writeMutexWarnings(definition(
                apiWrite("a1", "http://api.example.com/orders"),
                apiWrite("a2", "http://api.example.com/customers")));

        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().contains("同一主机"));
        assertTrue(warnings.getFirst().contains("api.example.com"));
    }

    @Test
    void dynamicTargetWarnsGlobalSerialization() {
        var warnings = validator().writeMutexWarnings(definition(
                apiWrite("a1", "http://{{host}}/orders"), dbWrite("w1", "", "t_order")));

        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().contains("动态变量"));
        assertTrue(warnings.getFirst().contains("所有写入节点"));
    }

    @Test
    void distinctTargetsProduceNoWarning() {
        assertTrue(validator().writeMutexWarnings(definition(
                dbWrite("w1", "", "t_order"), dbWrite("w2", "", "t_item"))).isEmpty());
        assertTrue(validator().writeMutexWarnings(definition(
                apiWrite("a1", "http://a.example.com/x"),
                apiWrite("a2", "http://b.example.com/x"))).isEmpty());
    }

    @Test
    void singleWriteNodeProducesNoWarning() {
        assertTrue(validator().writeMutexWarnings(definition(dbWrite("w1", "", "t_order"))).isEmpty());
    }

    @Test
    void unconfiguredWritesProduceNoWarning() {
        // 两个都未配置目标表：不参与推导，不能按「空目标」误判为同一张表
        assertTrue(validator().writeMutexWarnings(definition(
                dbWrite("w1", "", ""), dbWrite("w2", "", ""))).isEmpty());
        // 一个已配置、一个未配置：参与推导的只有一个目标，无冲突
        assertTrue(validator().writeMutexWarnings(definition(
                dbWrite("w1", "", "t_order"), dbWrite("w2", "", ""))).isEmpty());
        // API 写入未配置地址同样跳过，不报「含动态变量」
        assertTrue(validator().writeMutexWarnings(definition(
                dbWrite("w1", "", "t_order"), apiWrite("a1", ""))).isEmpty());
    }

    private static DefinitionValidator validator() {
        var validator = new DefinitionValidator();
        DataFlowTestSupport.inject(validator, "registry",
                DataFlowTestSupport.registry(new DbWriteNode(), new ApiWriteNode()));
        return validator;
    }

    private static DfDefinition definition(DfNodeSpec... nodes) {
        var def = new DfDefinition();
        def.getNodes().addAll(List.of(nodes));
        return def;
    }

    private static DfNodeSpec dbWrite(String id, String dsRef, String table) {
        var node = new DfNodeSpec();
        node.setId(id);
        node.setType("builtin:dbWrite");
        node.setName(id);
        node.getProperties().put("dsRef", dsRef);
        node.getProperties().put("table", table);
        return node;
    }

    private static DfNodeSpec apiWrite(String id, String url) {
        var node = new DfNodeSpec();
        node.setId(id);
        node.setType("builtin:apiWrite");
        node.setName(id);
        node.getProperties().put("url", url);
        return node;
    }
}
