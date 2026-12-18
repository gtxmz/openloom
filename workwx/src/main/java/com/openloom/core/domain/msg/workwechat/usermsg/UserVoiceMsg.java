package com.openloom.core.domain.msg.workwechat.usermsg;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户发送的语音消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class UserVoiceMsg extends UserMsg {
    //语音媒体文件id，可以调用获取媒体文件接口拉取数据，仅三天内有效
    private String mediaId;
    //语音格式，如amr，speex等
    private String format;
}
