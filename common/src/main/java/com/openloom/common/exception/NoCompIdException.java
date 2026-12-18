package com.openloom.common.exception;

public class NoCompIdException extends BusinessException {
    public NoCompIdException() {
        super("当前上下文环境无公司/租户ID");
    }

    public NoCompIdException(String msg) {
        super("当前上下文环境无公司/租户ID", msg);
    }
}
