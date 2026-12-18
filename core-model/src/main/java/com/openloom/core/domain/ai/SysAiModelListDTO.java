package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI模型列表/详情出参（不含密钥）
 */
@Data
public class SysAiModelListDTO {
    /**
     * 模型id
     */
    private Long id;
    /**
     * 模型名称（展示用）
     */
    @NotBlank(message = "参数[模型名称]不能为空")
    @Length(max = 100, message = "参数[模型名称]长度不能大于100")
    private String name;
    /**
     * 模型类型（DIALOG=对话模型，EMBEDDING=向量化模型）
     */
    @NotNull(message = "参数[模型类型]不能为空")
    private AiModelTypeEnum type;
    /**
     * 接口基础地址（OpenAI兼容协议，如 https://api.openai.com/v1）
     */
    @NotBlank(message = "参数[接口基础地址]不能为空")
    @Length(max = 500, message = "参数[接口基础地址]长度不能大于500")
    private String baseUrl;
    /**
     * 模型标识（如 gpt-4o、text-embedding-3-small）
     */
    @NotBlank(message = "参数[模型标识]不能为空")
    @Length(max = 100, message = "参数[模型标识]长度不能大于100")
    private String modelName;
    /**
     * 向量维度（EMBEDDING模型必须配置）
     */
    @Min(value = 1, message = "参数[向量维度]不能小于1")
    @Max(value = 65536, message = "参数[向量维度]不能大于65536")
    private Integer dim;
    /**
     * 上下文窗口大小（token，可空；为空时按不支持长上下文任务处理）
     */
    @Min(value = 1, message = "参数[上下文窗口]不能小于1")
    @Max(value = 2097152, message = "参数[上下文窗口]不能大于2097152")
    private Integer contextWindow;
    /**
     * 是否支持工具调用（可空，为空按不支持处理）
     */
    private Boolean supportTools;
    /**
     * 是否支持流式输出（可空，为空按不支持处理）
     */
    private Boolean supportStream;
    /**
     * 是否启用
     */
    @NotNull(message = "参数[是否启用]不能为空")
    private Boolean enabled;
    /**
     * 关联的接口客户端id（可空，用于代理、超时等配置的复用）
     */
    private Long clientId;
}
