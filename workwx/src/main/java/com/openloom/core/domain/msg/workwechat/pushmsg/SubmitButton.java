package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 提交按钮样式
 */
@Data
public class SubmitButton {
    // 按钮文案，建议不超过10个字，不填默认为提交
    private String text;
    // 提交按钮的key，会产生回调事件将本参数作为EventKey返回，最长支持1024字节
    private String key;
}
