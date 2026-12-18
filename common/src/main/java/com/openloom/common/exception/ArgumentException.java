package com.openloom.common.exception;

public class ArgumentException extends BusinessException {
    public ArgumentException() {
        super("参数错误");
    }

    public ArgumentException(String msg) {
        super("参数错误", msg);
    }

    public ArgumentException(String msg, Throwable cause) {
        super("参数错误", msg);
        initCause(cause);
    }
}
