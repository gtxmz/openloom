package com.openloom.core.domain.ai;

import com.openloom.common.domain.ai.ChatStreamChunk;
import com.openloom.common.domain.ai.Usage;
import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AI对话SSE协议测试：下行帧序列化（服务端→前端）与上行流式分片解析（上游→服务端）。
 *
 * <p>帧协议：meta → references → delta/reasoning* → done/error；前端按type分流、
 * 按source枚举（EMBED/URL）决定图片来源处理。帧序列化必须走 {@link JsonUtils#serializeApi(Object)}：
 * 枚举序列化为名称字符串（曾因自定义writeFeatures整体替换导致枚举输出ordinal、前端误判终态），
 * Long序列化为字符串（雪花id超出JS安全整数范围，数字形态下发给前端解析会丢失精度导致图片等请求参数错误），
 * 此处钉住帧序列化口径。</p>
 */
class AiChatProtocolSerializeTest {
    /**
     * meta帧仅携带会话id（字符串形态），其余帧字段不输出（可空字段默认省略）
     */
    @Test
    void metaFrameCarriesSessionIdOnly() {
        var json = JsonUtils.serializeApi(AiChatFrame.meta(123456789L));
        assertTrue(json.contains("\"type\":\"meta\""), json);
        assertTrue(json.contains("\"sessionId\":\"123456789\""), json);
        assertFalse(json.contains("content"), json);
        assertFalse(json.contains("references"), json);
        assertFalse(json.contains("usage"), json);
    }

    /**
     * references帧携带知识片段与配图：source枚举按名称输出、Long型id按字符串输出
     */
    @Test
    void referencesFrameKeepsProtocolShape() {
        var embedded = new SysAiChatReferenceImage();
        embedded.setImageId(1001L);
        embedded.setName("架构图");
        embedded.setExt("png");
        embedded.setSource(AiImageSourceEnum.EMBED);
        var external = new SysAiChatReferenceImage();
        external.setSource(AiImageSourceEnum.URL);
        external.setUrl("https://example.com/a.png");
        var reference = new SysAiChatReference();
        reference.setChunkId(11L);
        reference.setDocId(22L);
        reference.setDocName("产品手册.docx");
        reference.setSeq(3);
        reference.setSnippet("摘要");
        reference.setScore(0.87);
        reference.setImages(List.of(embedded, external));
        var json = JsonUtils.serializeApi(AiChatFrame.references(List.of(reference)));
        assertTrue(json.contains("\"type\":\"references\""), json);
        assertTrue(json.contains("\"chunkId\":\"11\""), json);
        assertTrue(json.contains("\"docId\":\"22\""), json);
        assertTrue(json.contains("\"imageId\":\"1001\""), json);
        assertTrue(json.contains("\"docName\":\"产品手册.docx\""), json);
        assertTrue(json.contains("\"score\":0.87"), json);
        assertTrue(json.contains("\"source\":\"EMBED\""), json);
        assertTrue(json.contains("\"source\":\"URL\""), json);
        assertTrue(json.contains("\"url\":\"https://example.com/a.png\""), json);
    }

    /**
     * 检索无命中时references帧输出空数组（前端按空引用渲染）
     */
    @Test
    void emptyReferencesFrameWritesEmptyArray() {
        var json = JsonUtils.serializeApi(AiChatFrame.references(List.of()));
        assertTrue(json.contains("\"references\":[]"), json);
    }

    /**
     * delta/error帧以content承载文本
     */
    @Test
    void textFramesCarryContent() {
        var delta = JsonUtils.serializeApi(AiChatFrame.delta("你好"));
        assertTrue(delta.contains("\"type\":\"delta\""), delta);
        assertTrue(delta.contains("\"content\":\"你好\""), delta);
        var error = JsonUtils.serializeApi(AiChatFrame.error("模型调用失败"));
        assertTrue(error.contains("\"type\":\"error\""), error);
        assertTrue(error.contains("\"content\":\"模型调用失败\""), error);
    }

    /**
     * done帧携带结束原因与token用量（用量为整型，不受Long字符串化影响）；上游未返回用量时usage不输出
     */
    @Test
    void doneFrameCarriesFinishReasonAndUsage() {
        var usage = new Usage();
        usage.setPrompt_tokens(11);
        usage.setCompletion_tokens(22);
        usage.setTotal_tokens(33);
        var json = JsonUtils.serializeApi(AiChatFrame.done("stop", usage));
        assertTrue(json.contains("\"type\":\"done\""), json);
        assertTrue(json.contains("\"finishReason\":\"stop\""), json);
        assertTrue(json.contains("\"prompt_tokens\":11"), json);
        assertTrue(json.contains("\"total_tokens\":33"), json);
        var noUsage = JsonUtils.serializeApi(AiChatFrame.done("stop", null));
        assertFalse(noUsage.contains("usage"), noUsage);
    }

    /**
     * 上游流式分片按OpenAI协议键名解析（delta.content/reasoning_content/finish_reason/usage）
     */
    @Test
    void streamChunkParsesUpstreamProtocol() {
        ChatStreamChunk content = JsonUtils.deserialize("{\"choices\":[{\"index\":0,\"delta\":{\"content\":\"你好\"}}]}", ChatStreamChunk.class);
        assertNotNull(content);
        assertEquals("你好", content.getChoices().getFirst().getDelta().getContent());
        ChatStreamChunk reasoning = JsonUtils.deserialize("{\"choices\":[{\"delta\":{\"reasoning_content\":\"思考中\"}}]}", ChatStreamChunk.class);
        assertNotNull(reasoning);
        assertEquals("思考中", reasoning.getChoices().getFirst().getDelta().getReasoning_content());
        ChatStreamChunk finish = JsonUtils.deserialize("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":2,\"total_tokens\":3}}", ChatStreamChunk.class);
        assertNotNull(finish);
        assertEquals("stop", finish.getChoices().getFirst().getFinish_reason());
        assertNotNull(finish.getUsage());
        assertEquals(3, finish.getUsage().getTotal_tokens());
    }
}
