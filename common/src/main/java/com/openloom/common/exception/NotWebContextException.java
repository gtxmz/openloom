package com.openloom.common.exception;

public class NotWebContextException extends BusinessException {
    public NotWebContextException() {
        super("web上下文环境异常");
    }

    public NotWebContextException(String msg) {
        super("web上下文环境异常", msg);
    }
}
