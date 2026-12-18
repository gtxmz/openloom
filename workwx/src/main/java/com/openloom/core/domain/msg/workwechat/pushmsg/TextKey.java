package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 卡片右上角更多操作按钮
 */
@Data
public class TextKey {
    // 操作的描述文案
    private String text;
    // 操作key值，用户点击后，会产生回调事件将本参数作为EventKey返回，回调事件会带上该key值，最长支持1024字节，不可重复
    private String key;
}
