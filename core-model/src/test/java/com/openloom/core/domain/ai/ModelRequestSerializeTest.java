package com.openloom.core.domain.ai;

import com.openloom.common.domain.ai.Message;
import com.openloom.common.domain.ai.ModelRequest;
import com.openloom.common.domain.ai.StreamOptions;
import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ModelRequest上游序列化测试。
 *
 * <p>OpenAI兼容上游对请求体有键名与可选性要求：采样参数为空时必须不输出（交由上游或模型默认），
 * 输出时键名必须符合协议（top_p/max_tokens为下划线）。一旦序列化特征或字段命名被改动，这里立即失败。</p>
 */
class ModelRequestSerializeTest {
    /**
     * 采样参数全空时不输出对应键（防上游因null值或非法字段拒绝请求）
     */
    @Test
    void omitsNullSamplingParams() {
        var request = new ModelRequest();
        request.setModel("qwen-plus");
        request.setStream(true);
        var json = JsonUtils.serialize(request);
        assertFalse(json.contains("temperature"), json);
        assertFalse(json.contains("top_p"), json);
        assertFalse(json.contains("max_tokens"), json);
    }

    /**
     * 采样参数输出时键名符合OpenAI协议（下划线）
     */
    @Test
    void usesOpenAiProtocolKeyNames() {
        var request = new ModelRequest();
        request.setModel("qwen-plus");
        request.setTemperature(new BigDecimal("0.7"));
        request.setTopP(new BigDecimal("0.9"));
        request.setMaxTokens(2048);
        var json = JsonUtils.serialize(request);
        assertTrue(json.contains("\"temperature\":0.7"), json);
        assertTrue(json.contains("\"top_p\":0.9"), json);
        assertTrue(json.contains("\"max_tokens\":2048"), json);
    }

    /**
     * 流式用量回传参数按OpenAI协议输出（stream_options.include_usage，上游据此在流末尾回传usage供前端展示速率）
     */
    @Test
    void writesStreamOptions() {
        var request = new ModelRequest();
        request.setModel("qwen-plus");
        request.setStream(true);
        var options = new StreamOptions();
        options.setIncludeUsage(true);
        request.setStreamOptions(options);
        var json = JsonUtils.serialize(request);
        assertTrue(json.contains("\"stream_options\":{\"include_usage\":true}"), json);
    }

    /**
     * 流式选项为空时不输出该键（非流式请求等其他调用方不受影响）
     */
    @Test
    void omitsNullStreamOptions() {
        var request = new ModelRequest();
        request.setModel("qwen-plus");
        var json = JsonUtils.serialize(request);
        assertFalse(json.contains("stream_options"), json);
    }

    /**
     * 多轮消息按role/content输出且保持顺序
     */
    @Test
    void writesMessagesInOrder() {
        var system = new Message();
        system.setRole("system");
        system.setContent("你是助手");
        var user = new Message();
        user.setRole("user");
        user.setContent("你好");
        var request = new ModelRequest();
        request.setModel("qwen-plus");
        request.setMessages(List.of(system, user));
        var json = JsonUtils.serialize(request);
        assertTrue(json.contains("\"role\":\"system\""), json);
        assertTrue(json.contains("\"role\":\"user\""), json);
        assertTrue(json.indexOf("你是助手") < json.indexOf("你好"), json);
    }
}
