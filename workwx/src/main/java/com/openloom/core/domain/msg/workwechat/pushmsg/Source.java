package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 卡片来源样式信息
 */
@Data
public class Source {
    // 来源图片的url，来源图片的尺寸建议为72*72
    private String icon_url;
    // 来源图片的描述，建议不超过20个字，（支持id转译）
    private String desc;
    // 来源文字的颜色，目前支持：0(默认) 灰色，1 黑色，2 红色，3 绿色
    private String desc_color;
}
