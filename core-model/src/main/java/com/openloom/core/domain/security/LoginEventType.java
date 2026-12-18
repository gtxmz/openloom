package com.openloom.core.domain.security;

public enum LoginEventType {
    //登录前，还没开始校验的时候，可以抛出异常以阻止登录，若抛出异常，会同时触发登录失败事件，此时若登录失败事件也抛出了异常，则会覆盖登录前事件的异常信息
    //对于单点登录等其他非账号密码的登录方式，可能不能捕获到beforeLogin事件，因为在登录校验成功前不知道要登录的用户
    BEFORE_LOGIN,
    LOGIN_SUCCESS,//登录成功（登录校验通过，但是还没返回token的时候，可以抛出异常以阻止登录）此处抛出异常不会触发登录失败事件
    LOGIN_FAILED,//登录失败，可通过抛出异常来更改接口返回的错误信息
    //登录被锁定（登录校验失败次数达到上限的情况下触发，注意该事件回调时的account是用户输入的，并不一定存在）
    LOGIN_LOCK,//可以抛出异常以阻止账号被锁定，但是该异常的信息会返回到登录接口上
    //账号级累计锁定（登录失败累计次数达到open-loom.login.account-lock-count上限时触发，与IP无关，account同样是用户输入的，并不一定存在）
    ACCOUNT_LOCK,//可以抛出异常以阻止账号被锁定，但是该异常的信息会返回到登录接口上
    LOGIN_UNLOCK,//登录解锁
    LOGIN_OUT,//退出登录，会忽略该事件监听者抛出的异常
}
