package com.openloom.common.exception;

public class NotAllowedException extends BusinessException {
    public NotAllowedException() {
        super("操作不允许！");
    }

    public NotAllowedException(String msg) {
        super("操作不允许", msg);
    }
}
