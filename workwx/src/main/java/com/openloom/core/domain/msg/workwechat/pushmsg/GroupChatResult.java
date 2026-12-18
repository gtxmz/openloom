package com.openloom.core.domain.msg.workwechat.pushmsg;

import com.openloom.core.domain.msg.workwechat.BaseResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class GroupChatResult extends BaseResult {
    //仅创建群聊会话时此参数有值
    private String chatid;
    //仅获取群聊会话时此参数有值
    private ChatInfo chat_info;
}
