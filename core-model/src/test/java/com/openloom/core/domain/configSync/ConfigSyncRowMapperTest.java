package com.openloom.core.domain.configSync;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 行映射器测试：字典引用的两条通道（主键 dictId、编码 dictCode）与字典项业务键口径。
 * <p>
 * 字典主键必须与其他对象 ID 一样参与依赖闭包，否则模型字段引用的字典不会自动进包；
 * 编码通道用于只存 dictCode 的配置 JSON，由同步包构建器解析到具体字典对象。
 */
class ConfigSyncRowMapperTest {

    private final ConfigSyncRowMapper rowMapper = new ConfigSyncRowMapper();

    @Test
    void dictIdIsCollectedAsReference() {
        var row = new LinkedHashMap<String, Object>();
        row.put("dictId", 77L);

        assertTrue(rowMapper.collectRefIds(row).contains(77L), "字典主键必须作为引用键参与依赖闭包");
    }

    @Test
    void nestedDictIdIsCollectedAsReference() {
        var row = new LinkedHashMap<String, Object>();
        row.put("schema", "{\"fields\":[{\"key\":\"status\",\"dictId\":88}]}");

        assertTrue(rowMapper.collectRefIds(row).contains(88L), "内容 JSON 内的字典主键同样参与依赖闭包");
    }

    @Test
    void dictCodeIsCollectedForResolution() {
        var row = new LinkedHashMap<String, Object>();
        row.put("schema", "{\"fields\":[{\"key\":\"status\",\"dictCode\":\"order_status\"}]}");

        assertTrue(rowMapper.collectDictCodes(row).contains("order_status"));
    }

    @Test
    void dictItemBusinessKeyCarriesOwnerForeignKey() {
        var row = new LinkedHashMap<String, Object>();
        row.put("dictId", 5L);
        row.put("value", "1");

        assertEquals("5/1", rowMapper.businessKey(SyncObjectKind.DICT_ITEM, row),
                "字典项业务键须含父外键，不同字典下同值不应互相误判");
    }

    @Test
    void dictBusinessKeyIsCode() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 5L);
        row.put("code", "order_status");

        assertEquals("order_status", rowMapper.businessKey(SyncObjectKind.DICT, row));
    }

    /**
     * 查询脚本业务键必须带所属业务：脚本已改为业务内唯一，不同业务下的同名同类型脚本是两个独立对象；
     * 业务键漏掉 businessId 会让同步包把跨业务同名脚本误判为同一行而互相覆盖
     */
    @Test
    void queryScriptBusinessKeyCarriesBusinessScope() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("businessId", 12L);
        row.put("scene", "QUERY_PAGE");
        row.put("name", "orders");

        assertEquals("12/QUERY_PAGE/orders", rowMapper.businessKey(SyncObjectKind.QUERY_SCRIPT, row));

        row.put("businessId", 13L);
        assertEquals("13/QUERY_PAGE/orders", rowMapper.businessKey(SyncObjectKind.QUERY_SCRIPT, row));
    }

    @Test
    void onlineCompCodesAreCollectedFromNestedSchema() {
        var row = new LinkedHashMap<String, Object>();
        row.put("schema", "{\"children\":[{\"type\":\"x-online-order_widget\"},"
                + "{\"props\":{\"slots\":[{\"type\":\"x-online-detail_panel\"}]}}]}");

        var codes = rowMapper.collectOnlineCompCodes(row);

        assertEquals(2, codes.size(), "嵌套 children/slots 内的组件类型都要扫到");
        assertTrue(codes.contains("order_widget"));
        assertTrue(codes.contains("detail_panel"));
    }

    @Test
    void onlineCompCodesAreDeduped() {
        var row = new LinkedHashMap<String, Object>();
        row.put("schema", "{\"children\":[{\"type\":\"x-online-order_widget\"},"
                + "{\"type\":\"x-online-order_widget\"}]}");

        assertEquals(1, rowMapper.collectOnlineCompCodes(row).size());
    }

    @Test
    void onlineCompPrefixWithoutCodeIsIgnored() {
        var row = new LinkedHashMap<String, Object>();
        row.put("schema", "{\"children\":[{\"type\":\"x-online-\"},{\"type\":\"x-online-  \"}]}");

        assertTrue(rowMapper.collectOnlineCompCodes(row).isEmpty(), "空编码不应进入引用集合");
    }

    @Test
    void onlineCompTypeOutsideTypeKeyIsIgnored() {
        var row = new LinkedHashMap<String, Object>();
        row.put("schema", "{\"children\":[{\"label\":\"x-online-order_widget\"}]}");

        assertTrue(rowMapper.collectOnlineCompCodes(row).isEmpty(), "只有 type 字段才表示组件类型");
    }

    @Test
    void onlineCompCodesAreScannedFromStructuredValue() {
        var node = new LinkedHashMap<String, Object>();
        node.put("type", "x-online-order_widget");
        var row = new LinkedHashMap<String, Object>();
        row.put("schema", node);

        assertTrue(rowMapper.collectOnlineCompCodes(row).contains("order_widget"),
                "已反序列化的结构化值同样要扫");
    }

    @Test
    void invalidJsonDoesNotBreakOnlineCompScan() {
        var row = new LinkedHashMap<String, Object>();
        row.put("schema", "{x-online-order_widget");

        assertTrue(rowMapper.collectOnlineCompCodes(row).isEmpty(), "非法 JSON 不得抛异常");
    }

    /**
     * 上级/模型字段/上一节点指定人员三种来源都由运行期动态解析，不存在静态审批人清单；
     * 前端保存节点时会无条件写入空的自定义配置，预检不能据此提示「未配置任何审批人」
     */
    @Test
    void dynamicAssigneeTypesWithEmptyCustomConfigProduceNoWarning() {
        for (var type : List.of("level", "model", "prev")) {
            var refs = rowMapper.collectOrgRefs(manualRow(type, "{}"));

            assertTrue(refs.getWarnings().isEmpty(), "审批人来源[" + type + "]为空自定义配置时不应产生告警");
        }
    }

    /**
     * 自定义来源（含来源缺失的历史数据，与运行时按 custom 兼容）四组全空时，
     * 运行期必然取不到审批人，预检必须保留原提示
     */
    @Test
    void staticAssigneeTypesWithEmptyCustomConfigProduceWarning() {
        for (var type : List.of("custom", "")) {
            var refs = rowMapper.collectOrgRefs(manualRow(type, "{}"));

            assertEquals(1, refs.getWarnings().size(), "审批人来源[" + type + "]为空自定义配置时必须提示");
            assertTrue(refs.getWarnings().get(0).contains("未配置任何审批人"));
        }
    }

    /**
     * 构造含单个「主管审批」人工节点的工作流行
     *
     * @param assigneeType    审批人来源（空串表示历史数据缺失该字段）
     * @param customAssignees 自定义审批人配置 JSON
     * @return 工作流行快照
     */
    private Map<String, Object> manualRow(String assigneeType, String customAssignees) {
        var typeField = assigneeType.isEmpty() ? "" : "\"assigneeType\":\"" + assigneeType + "\",";
        var row = new LinkedHashMap<String, Object>();
        row.put("definition", "{\"nodes\":[{\"id\":\"n1\",\"type\":\"manual\",\"name\":\"主管审批\","
                + "\"properties\":{" + typeField + "\"customAssignees\":" + customAssignees + "}}]}");
        return row;
    }
}
