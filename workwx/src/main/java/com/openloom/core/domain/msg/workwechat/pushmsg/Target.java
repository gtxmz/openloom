package com.openloom.core.domain.msg.workwechat.pushmsg;

/**
 * 消息接收者
 */
public record Target (
    // 消息接收者（工号,多个接收者用|分隔，最多支持1000个）特殊情况：指定为@all，则向关注该企业应用的全部成员发送
    String touser,
    // 部门ID列表，多个接收者用‘|’分隔，最多支持100个。当touser为@all时忽略本参数
    String toparty,
    // 接收消息的标签，标签ID列表，多个接收者用‘|’分隔，最多支持100个。当touser为"@all"时忽略本参数
    String totag,
    // 企业微信应用名称，SysWorkWxAppInfoEntity的name字段，为空则取系统中第一个应用
    String appName){
}
