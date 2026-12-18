package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 二级标题+文本
 */
@Data
public class HorizontalContent {
    // 链接类型，0或不填代表不是链接，1 代表跳转url，2 代表下载附件，3 代表点击跳转成员详情
    private Integer type;
    // 二级标题，建议不超过5个字
    private String keyname;
    // 二级文本，如果horizontal_content_list.type是2，该字段代表文件名称（要包含文件类型），建议不超过30个字，（支持id转译）
    private String value;
    // 链接跳转的url，type是1时必填
    private String url;
    // 附件的media_id，type是2时必填
    private String media_id;
    // 成员详情的userid，type是3时必填
    private String userid;
}
