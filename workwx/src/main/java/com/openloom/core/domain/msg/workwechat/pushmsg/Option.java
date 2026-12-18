package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 下拉式的选择器的选项
 */
@Data
public class Option {
    // 下拉式的选择器选项的id，用户提交后，会产生回调事件，回调事件会带上该id值表示该选项，最长支持128字节，不可重复
    private String id;
    // 下拉式的选择器选项的文案，建议不超过16个字
    private String text;
}
