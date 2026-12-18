package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 群聊中的图文消息
 */
@Data
public class ChatNews {
    // 标题，不超过128个字节，超过会自动截断，必填
    private String title;
    // 描述，不超过512个字节，超过会自动截断
    private String description;
    // 点击后跳转的链接，必填
    private String url;
    // 图文消息的图片链接，最长2048字节，支持JPG、PNG格式，较好的效果为大图 1068*455，小图150*150。
    private String picurl;
}
