package com.openloom.core.domain.msg.workwechat.usermsg;

/**
 * 用户发送给企业后端应用的消息格式
 */
public enum UserMsgType {
    text,//文本消息，格式为UserTextMsg
    image,//图片消息，格式为UserImageMsg
    voice,//语音消息，格式为UserVoiceMsg
    video,//视频消息，格式为UserVideoMsg
    location,//位置消息，格式为UserLocationMsg
    link,//链接消息，格式为UserLinkMsg
}
