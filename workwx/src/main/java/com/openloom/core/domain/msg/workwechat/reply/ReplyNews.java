package com.openloom.core.domain.msg.workwechat.reply;

import lombok.Data;

/**
 * 图文消息中的列表内的图文格式
 */
@Data
public class ReplyNews {
    // 标题，不超过128个字节，超过会自动截断（支持id转译），必填
    private String title;
    // 描述，不超过512个字节，超过会自动截断（支持id转译）
    private String description;
    // 点击后跳转的链接
    private String url;
    // 图文消息的图片链接，支持JPG、PNG格式，较好的效果为大图640320，小图8080
    private String picurl;
}
