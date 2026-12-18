package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 回复文本消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReplyTextMsg extends ReplyMsg {
    private String content;

    @Override
    public String toXmlString() {
        AssertUtils.notEmpty(content,"消息内容不能为空");
        if (msgType != ReplyMsgType.text) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyTextMsg");
        }
        var document = createDocument();
        var content = document.createElement("Content");
        content.setTextContent(this.content);
        document.appendChild(content);
        return documentToString(document);
    }
}
