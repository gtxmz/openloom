package com.openloom.core.service.bizDesign;

import com.openloom.core.domain.bizDesign.ContentKind;
import com.openloom.core.domain.msg.OutputChannel;

/**
 * 内容消毒出口接口：供消息/通知等出口通道净化富文本正文，
 * 实现位于内容型字段所属业务域，调用方只依赖本接口。
 */
public interface IContentSanitizer {

    /**
     * 按内容类型净化单值
     *
     * @param kind    内容类型（null 与 NONE 恒等放行）
     * @param content 待净化内容（null 原样返回）
     * @return 净化后内容
     */
    String sanitize(ContentKind kind, String content);

    /**
     * 按输出通道净化正文
     *
     * @param channel 输出通道
     * @param content 待净化内容
     * @return 净化后内容
     */
    String sanitizeForChannel(OutputChannel channel, String content);
}
