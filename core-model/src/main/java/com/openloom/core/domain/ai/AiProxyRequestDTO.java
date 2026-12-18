package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.NotNull;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 模型代理请求（OpenAI兼容：支持工具定义与工具角色消息）
 */
@Data
public class AiProxyRequestDTO {
    /**
     * 模型配置id
     */
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    /**
     * 消息列表（含 system/user/assistant/tool 角色，原样透传上游）
     */
    @NotEmpty(message = "消息列表不能为空")
    private List<Map<String, Object>> messages;
    /**
     * 工具定义列表（可空）
     */
    private List<Map<String, Object>> tools;
    /**
     * 工具选择策略（可空，如 auto/none 或指定工具对象）
     */
    private Object toolChoice;
    /**
     * 采样温度（可空，为空时取模型配置默认值）
     */
    private BigDecimal temperature;
    /**
     * 单次生成最大token数（可空，为空时取模型配置默认值）
     */
    private Integer maxTokens;
}
