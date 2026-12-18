package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 图片样式
 */
@Data
public class CardImage {
    // 图片的url
    private String url;
    // 图片的宽高比，宽高比要小于2.25，大于1.3，不填该参数默认1.3
    private Float aspect_ratio;
}
