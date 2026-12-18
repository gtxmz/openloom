package com.openloom.core.service.impl.dyapi;

import com.openloom.core.domain.dyapi.SysDyApiDTO;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设计 DTO 流定义取值口径测试：编辑态 flow 键优先于持久化 flowDefinition 原文。
 *
 * <p>编辑页保存同时携带设计器当前图（flow）与 getById 回显的生效定义原文（flowDefinition），
 * 取值必须取 flow，否则保存草稿会用旧定义覆盖新图。</p>
 */
class DynamicApiFlowJsonOfTest {

    @Test
    void flowPreferredOverPersistedDefinition() {
        var dto = new SysDyApiDTO();
        dto.setFlow(definition("newNode"));
        dto.setFlowDefinition("{\"nodes\":[{\"id\":\"oldNode\"}]}");
        var json = DynamicApiService.flowJsonOf(dto);
        assertTrue(json.contains("newNode"));
        assertFalse(json.contains("oldNode"));
    }

    @Test
    void fallsBackToPersistedDefinitionWithoutFlow() {
        var dto = new SysDyApiDTO();
        dto.setFlowDefinition("{\"nodes\":[{\"id\":\"persisted\"}]}");
        assertEquals("{\"nodes\":[{\"id\":\"persisted\"}]}", DynamicApiService.flowJsonOf(dto));
    }

    @Test
    void fallsBackToPersistedDefinitionWhenFlowBlank() {
        var dto = new SysDyApiDTO();
        dto.setFlow(" ");
        dto.setFlowDefinition("{\"nodes\":[{\"id\":\"persisted\"}]}");
        assertEquals("{\"nodes\":[{\"id\":\"persisted\"}]}", DynamicApiService.flowJsonOf(dto));
    }

    @Test
    void returnsNullWhenBothEmpty() {
        assertNull(DynamicApiService.flowJsonOf(new SysDyApiDTO()));
    }

    private static Map<String, Object> definition(String nodeId) {
        var node = new LinkedHashMap<String, Object>();
        node.put("id", nodeId);
        var flow = new LinkedHashMap<String, Object>();
        flow.put("nodes", List.of(node));
        return flow;
    }
}
