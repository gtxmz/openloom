package com.openloom.common.domain.ai;

import lombok.Data;

@Data
public class Usage {
    /**
     * 用户的输入转换成 Token 后的长度
     */
    private Integer prompt_tokens;
    /**
     * 模型生成回复转换为 Token 后的长度
     */
    private Integer completion_tokens;
    /**
     * prompt_tokens与completion_tokens的总和
     */
    private Integer total_tokens;
    /**
     * 输出转换为 Token 后的详细信息
     */
    private CompletionTokensDetails completionTokensDetails;
    /**
     * 输入数据的 Token 细粒度分类
     */
    private PromptTokensDetails promptTokensDetails;
}
