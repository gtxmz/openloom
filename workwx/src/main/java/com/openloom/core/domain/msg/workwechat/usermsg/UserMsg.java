package com.openloom.core.domain.msg.workwechat.usermsg;

import com.openloom.common.exception.ArgumentException;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户发送的消息的父类
 */
@Data
public class UserMsg {
    //企业id
    private String corpId;
    //应用id
    private String agentId;
    //发送消息的成员ID（工号）
    private String userId;
    //消息创建时间
    private LocalDateTime createTime;
    //消息类型
    private UserMsgType msgType;
    //消息id
    private Long msgId;

    public UserTextMsg getTextMsg() {
        if (!msgType.equals(UserMsgType.text)) {
            throw new ArgumentException("当前消息类型是" + msgType + "，不是文本消息");
        }
        return (UserTextMsg) this;
    }

    public UserImageMsg getImageMsg() {
        if (!msgType.equals(UserMsgType.image)) {
            throw new ArgumentException("当前消息类型是" + msgType + "，不是图片消息");
        }
        return (UserImageMsg) this;
    }

    public UserVoiceMsg getVoiceMsg() {
        if (!msgType.equals(UserMsgType.voice)) {
            throw new ArgumentException("当前消息类型是" + msgType + "，不是语音消息");
        }
        return (UserVoiceMsg) this;
    }

    public UserVideoMsg getVideoMsg() {
        if (!msgType.equals(UserMsgType.video)) {
            throw new ArgumentException("当前消息类型是" + msgType + "，不是视频消息");
        }
        return (UserVideoMsg) this;
    }

    public UserLocationMsg getLocationMsg() {
        if (!msgType.equals(UserMsgType.location)) {
            throw new ArgumentException("当前消息类型是" + msgType + "，不是位置消息");
        }
        return (UserLocationMsg) this;
    }

    public UserLinkMsg getLinkMsg() {
        if (!msgType.equals(UserMsgType.link)) {
            throw new ArgumentException("当前消息类型是" + msgType + "，不是链接消息");
        }
        return (UserLinkMsg) this;
    }
}
