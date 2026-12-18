package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 回复视频消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReplyVideoMsg extends ReplyMsg {
    private String mediaId;
    //视频消息的标题,不超过128个字节，超过会自动截断
    private String title;
    //视频消息的描述,不超过512个字节，超过会自动截断
    private String description;

    @Override
    public String toXmlString() {
        AssertUtils.notEmpty(mediaId,"mediaId不能为空");
        if (msgType != ReplyMsgType.video) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyVideoMsg");
        }
        var document = createDocument();
        var video = document.createElement("Video");
        var mediaId = document.createElement("MediaId");
        mediaId.setTextContent(this.mediaId);
        video.appendChild(mediaId);
        if (StringUtils.isNotEmpty(title)) {
            var title = document.createElement("Title");
            title.setTextContent(this.title);
            video.appendChild(title);
        }
        if (StringUtils.isNotEmpty(description)) {
            var description = document.createElement("Description");
            description.setTextContent(this.description);
            video.appendChild(description);
        }
        document.appendChild(video);
        return documentToString(document);
    }
}
