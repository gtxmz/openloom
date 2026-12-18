package com.openloom.core.domain.msg.workwechat.usermsg;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户发送的图片消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class UserImageMsg extends UserMsg {
    //图片链接
    private String picUrl;
    //图片媒体文件id，可以调用获取媒体文件接口拉取，仅三天内有效
    private String mediaId;
}
