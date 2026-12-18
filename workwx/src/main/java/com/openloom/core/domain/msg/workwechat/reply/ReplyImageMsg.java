package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.XSlf4j;

/**
 * 回复图片消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
@XSlf4j
public class ReplyImageMsg extends ReplyMsg {
    private String mediaId;

    @Override
    public String toXmlString() {
        AssertUtils.notEmpty(mediaId,"mediaId不能为空");
        if (msgType != ReplyMsgType.image) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyImageMsg");
        }
        var document = createDocument();
        var image = document.createElement("Image");
        var mediaId = document.createElement("MediaId");
        mediaId.setTextContent(this.mediaId);
        image.appendChild(mediaId);
        document.appendChild(image);
        return documentToString(document);
    }
}
