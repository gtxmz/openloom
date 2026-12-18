package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

@Data
public class MpNews {
    // 标题，必填，不超过128个字节，超过会自动截断
    private String title;
    // 图文消息缩略图的media_id, 必填，可以通过素材管理接口获得。此处thumb_media_id即上传接口返回的media_id
    private String thumb_media_id;
    // 图文消息的作者，不超过64个字节，非必填
    private String author;
    // 图文消息点击“阅读原文”之后的页面链接，非必填
    private String content_source_url;
    // 图文消息的内容，支持html标签，不超过666 K个字节，必填
    private String content;
    // 图文消息的描述，不超过512个字节，超过会自动截断，非必填
    private String digest;
}
