package com.openloom.core.domain.msg.workwechat.usermsg;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户发送的视频消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class UserVideoMsg extends UserMsg {
    //视频媒体文件id，可以调用获取媒体文件接口拉取数据，仅三天内有效
    private String mediaId;
    //视频消息缩略图的媒体id，可以调用获取媒体文件接口拉取数据，仅三天内有效
    private String thumbMediaId;
}
