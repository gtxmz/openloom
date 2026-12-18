package com.openloom.core.domain.msg.workwechat.pushmsg;

import com.openloom.core.domain.msg.workwechat.BaseResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 企业微信应用消息推送接口的原始响应（仅实现内部解析使用，对外统一转换为
 * {@link com.openloom.core.domain.msg.MsgPushResult}）。
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class WorkwechatSendResult extends BaseResult {
    /**
     * 不合法的工号（不区分大小写，统一转为小写）：部分接收人无权限或不存在时，发送仍执行并返回这些账号
     */
    private String invaliduser;
    /**
     * 不合法的部门id
     */
    private String invalidparty;
    /**
     * 不合法的标签id
     */
    private String invalidtag;
    /**
     * 没有基础接口许可（包含已过期）的工号
     */
    private String unlicenseduser;
    /**
     * 消息id，用于撤回应用消息
     */
    private String msgid;
    /**
     * 仅“按钮交互型”“投票选择型”“多项选择型”模板卡片消息返回，用于更新模板卡片消息，24小时内有效且只能使用一次
     */
    private String response_code;
}
