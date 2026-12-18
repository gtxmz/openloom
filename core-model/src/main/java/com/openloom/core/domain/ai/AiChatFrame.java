package com.openloom.core.domain.ai;

import com.openloom.common.domain.ai.Usage;
import lombok.Data;

import java.util.List;

/**
 * AI对话SSE帧
 * 帧类型：meta=会话信息（首帧），references=检索引用，delta=正文增量，reasoning=推理增量，done=正常完成，error=错误结束
 */
@Data
public class AiChatFrame {
    /**
     * 帧类型-会话信息
     */
    public static final String TYPE_META = "meta";
    /**
     * 帧类型-检索引用
     */
    public static final String TYPE_REFERENCES = "references";
    /**
     * 帧类型-正文增量
     */
    public static final String TYPE_DELTA = "delta";
    /**
     * 帧类型-推理增量
     */
    public static final String TYPE_REASONING = "reasoning";
    /**
     * 帧类型-正常完成
     */
    public static final String TYPE_DONE = "done";
    /**
     * 帧类型-错误结束
     */
    public static final String TYPE_ERROR = "error";

    /**
     * 帧类型（meta/references/delta/reasoning/done/error）
     */
    private String type;
    /**
     * 会话id（meta帧）
     */
    private Long sessionId;
    /**
     * 增量内容（delta/reasoning帧）或错误信息（error帧）
     */
    private String content;
    /**
     * 检索引用（references帧）
     */
    private List<SysAiChatReference> references;
    /**
     * 结束原因（done帧，stop=自然停止/length=长度超限）
     */
    private String finishReason;
    /**
     * token用量（done帧，上游返回时）
     */
    private Usage usage;

    /**
     * 构建会话信息帧
     *
     * @param sessionId 会话id
     * @return 帧对象
     */
    public static AiChatFrame meta(Long sessionId) {
        var frame = new AiChatFrame();
        frame.setType(TYPE_META);
        frame.setSessionId(sessionId);
        return frame;
    }

    /**
     * 构建检索引用帧
     *
     * @param references 检索引用列表
     * @return 帧对象
     */
    public static AiChatFrame references(List<SysAiChatReference> references) {
        var frame = new AiChatFrame();
        frame.setType(TYPE_REFERENCES);
        frame.setReferences(references);
        return frame;
    }

    /**
     * 构建正文增量帧
     *
     * @param content 增量文本
     * @return 帧对象
     */
    public static AiChatFrame delta(String content) {
        var frame = new AiChatFrame();
        frame.setType(TYPE_DELTA);
        frame.setContent(content);
        return frame;
    }

    /**
     * 构建推理增量帧
     *
     * @param content 增量推理文本
     * @return 帧对象
     */
    public static AiChatFrame reasoning(String content) {
        var frame = new AiChatFrame();
        frame.setType(TYPE_REASONING);
        frame.setContent(content);
        return frame;
    }

    /**
     * 构建正常完成帧
     *
     * @param finishReason 结束原因
     * @param usage        token用量（可空）
     * @return 帧对象
     */
    public static AiChatFrame done(String finishReason, Usage usage) {
        var frame = new AiChatFrame();
        frame.setType(TYPE_DONE);
        frame.setFinishReason(finishReason);
        frame.setUsage(usage);
        return frame;
    }

    /**
     * 构建错误结束帧
     *
     * @param message 错误信息
     * @return 帧对象
     */
    public static AiChatFrame error(String message) {
        var frame = new AiChatFrame();
        frame.setType(TYPE_ERROR);
        frame.setContent(message);
        return frame;
    }
}
