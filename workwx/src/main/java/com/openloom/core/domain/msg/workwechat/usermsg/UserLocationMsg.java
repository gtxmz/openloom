package com.openloom.core.domain.msg.workwechat.usermsg;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户发送的位置消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class UserLocationMsg extends UserMsg {
    //地理位置纬度
    private String locationX;
    //地理位置经度
    private String locationY;
    //地图缩放大小
    private String scale;
    //地理位置信息
    private String label;
}
