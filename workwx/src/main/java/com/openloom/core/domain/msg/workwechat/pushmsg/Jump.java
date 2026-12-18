package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 跳转指引样式
 */
@Data
public class Jump {
    // 跳转链接类型，0或不填代表不是链接，1 代表跳转url，2 代表跳转小程序
    private Integer type;
    // 跳转链接样式的文案内容，建议不超过18个字
    private String title;
    // 跳转链接的url，type是1时必填
    private String url;
    // 跳转链接的小程序的appid，必须是与当前应用关联的小程序，type是2时必填
    private String appid;
    // 跳转链接的小程序的pagepath，type是2时选填
    private String pagepath;
}
