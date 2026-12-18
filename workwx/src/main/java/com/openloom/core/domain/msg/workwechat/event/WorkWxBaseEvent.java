package com.openloom.core.domain.msg.workwechat.event;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class WorkWxBaseEvent {
    //企业ID
    private String corpId;
    //企业微信应用id
    private String agentId;
    //用户工号
    private String userCode;
    //事件的创建时间
    private LocalDateTime createTime;
}
