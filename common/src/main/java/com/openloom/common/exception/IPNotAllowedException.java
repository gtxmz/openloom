package com.openloom.common.exception;

public class IPNotAllowedException extends BusinessException {
    public IPNotAllowedException(){
        super("您的IP不允许访问");
    }
    public IPNotAllowedException(String msg){
        super("您的IP不允许访问",msg);
    }
}
