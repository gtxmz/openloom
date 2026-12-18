package com.openloom.common.exception;

public class InsertException extends BusinessException {
    public InsertException() {
        super("新增失败");
    }

    public InsertException(String msg) {
        super("新增失败", msg);
    }
}
