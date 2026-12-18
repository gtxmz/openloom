package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 按钮
 */
@Data
public class Button {
    // 按钮文案，建议不超过10个字
    private String text;
    // 按钮点击事件类型，0 或不填代表回调点击事件，1 代表跳转url
    private Integer style;
    // 按钮key值，用户点击后，会产生回调事件将本参数作为EventKey返回，回调事件会带上该key值，最长支持1024字节，不可重复，button_list.type是0时必填
    private String key;
}
