package com.openloom.core.domain.msg.workwechat.usermsg;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户发送的文本消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class UserTextMsg extends UserMsg {
    //消息内容
    private String content;
}
