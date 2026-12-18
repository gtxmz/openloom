package com.openloom.core.domain.log;

import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 企业微信主动发送消息日志
 */
@Data
@FieldNameConstants
public class SysWorkWechatSendLogDTO {
    /**
     * 表的主键，雪花id，数字较大，前端直接接收有可能会导致丢失精度，故在app.yml中longAsString配置为true，转json后会变成字符串
     */
    private Long id;
    /**
     * 企业微信应用ID
     */
    private Long appId;
    /**
     * 企业微信应用名称
     */
    private String appName;
    /**
     * 外部接口编码
     */
    private String apiConfigCode;
    /**
     * 消息类型
     */
    private String msgType;
    /**
     * 接收成员
     */
    private String touser;
    /**
     * 接收部门
     */
    private String toparty;
    /**
     * 接收标签
     */
    private String totag;
    /**
     * 请求体（列表不返回，详情返回）
     */
    private String body;
    /**
     * 接口返回结果（列表不返回，详情返回）
     */
    private String result;
    /**
     * 消息id
     */
    private String msgId;
    /**
     * 企业微信错误码
     */
    private Integer errcode;
    /**
     * 企业微信错误信息
     */
    private String errmsg;
    /**
     * 是否成功
     */
    private Boolean success;
    /**
     * 请求耗时（毫秒）
     */
    private Long cost;
    /**
     * 发送时间
     */
    private LocalDateTime time;
}
