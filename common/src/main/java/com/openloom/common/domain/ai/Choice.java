package com.openloom.common.domain.ai;

import lombok.Data;

@Data
public class Choice {
    /**
     * 本次调用模型输出的消息
     */
    private Message message;
    /**
     * 有三种情况：
     * 因触发输入参数中的stop条件，或自然停止输出时为stop；
     * 因生成长度过长而结束为length；
     * 因需要调用工具而结束为tool_calls
     */
    private String finish_reason;
    /**
     * 当前响应在choices数组中的序列编号
     */
    private Integer index;
}
