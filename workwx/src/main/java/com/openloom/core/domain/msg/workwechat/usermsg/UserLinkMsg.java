package com.openloom.core.domain.msg.workwechat.usermsg;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户发送的链接消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class UserLinkMsg extends UserMsg {
    //标题
    private String title;
    //描述
    private String description;
    //链接跳转的url
    private String url;
    //封面缩略图的url
    private String picUrl;
}
