package com.openloom.common.exception;

public class ExpireException extends BusinessException {
    public ExpireException() {
        super("信息失效");
    }

    public ExpireException(String msg) {
        super("信息失效", msg);
    }
}
