package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 回复语音消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReplyVoiceMsg extends ReplyMsg {
    private String mediaId;

    @Override
    public String toXmlString() {
        AssertUtils.notEmpty(mediaId,"mediaId不能为空");
        if (msgType != ReplyMsgType.voice) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyVoiceMsg");
        }
        var document = createDocument();
        var voice = document.createElement("Voice");
        var mediaId = document.createElement("MediaId");
        mediaId.setTextContent(this.mediaId);
        voice.appendChild(mediaId);
        document.appendChild(voice);
        return documentToString(document);
    }
}
