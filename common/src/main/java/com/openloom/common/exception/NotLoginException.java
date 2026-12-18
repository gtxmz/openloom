package com.openloom.common.exception;

public class NotLoginException extends BusinessException {
    public NotLoginException(){
        super(401,"未登录");
    }
}
