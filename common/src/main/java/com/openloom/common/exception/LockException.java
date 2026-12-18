package com.openloom.common.exception;

public class LockException extends BusinessException {
    public LockException() {
        super("业务繁忙，请稍后再试！");
    }

    public LockException(String msg) {
        super(msg);
    }

    public LockException(String title, String msg) {
        super(title, msg);
    }
}
