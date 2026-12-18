package com.openloom.core.constant;

public class Cookies {
    //让前端显示消息的内容
    public static final String MSG_KEY = "openloom_msgKey";
    public static final String MSG_TYPE = "openloom_msgType";
    //登录态标记cookie：值恒为"1"（不含敏感信息），供前端判断登录态；token会话cookie为HttpOnly后JS读不到
    public static final String LOGIN_FLAG = "openloom_loginFlag";
}
