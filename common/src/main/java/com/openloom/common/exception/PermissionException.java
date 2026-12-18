package com.openloom.common.exception;

public class PermissionException extends BusinessException {
    public PermissionException() {
        super("权限不足");
    }

    public PermissionException(String msg) {
        super("权限不足", msg);
    }
}
