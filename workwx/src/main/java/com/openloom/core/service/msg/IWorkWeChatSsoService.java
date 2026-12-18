package com.openloom.core.service.msg;

import com.openloom.core.domain.msg.workwechat.sso.SsoResult;

/**
 * 企业微信 SSO 能力：用网页授权 code 换取企业成员信息。
 *
 * @since 0.0.1
 */
public interface IWorkWeChatSsoService {
    /**
     * 用授权 code 换取企业成员信息
     *
     * @param code    网页授权 code，必填
     * @param appName 企业微信应用名称，为空时取默认应用
     * @return 用户信息结果（含 UserId 与错误码），请求失败时为 null
     */
    SsoResult getSsoUserInfo(String code, String appName);
}
