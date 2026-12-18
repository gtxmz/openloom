package com.openloom.common.exception;

public class ValidException extends BusinessException {
    public ValidException() {
        super("参数校验失败");
    }

    public ValidException(String msg) {
        super("参数校验失败", msg);
    }
}
