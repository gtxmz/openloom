package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 卡片二级垂直内容
 */
@Data
public class VerticalContent {
    // 卡片二级标题，建议不超过38个字
    private String title;
    // 二级普通文本，建议不超过160个字
    private String desc;
}
