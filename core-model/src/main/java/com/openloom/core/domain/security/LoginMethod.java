package com.openloom.core.domain.security;

public enum LoginMethod {
    PWD,//账号密码登录
    SSO,//普通单点登录
    AD_SSO,//域控单点登录
    WORK_WX_SSO,//企业微信单点登录
    REPORT_SSO,//帆软报表单点登录
    SIMULATE,//模拟登录
    RESTRICTED,//受限待办免登（外部OA待办链接）
    LOGOUT,//登出
}
