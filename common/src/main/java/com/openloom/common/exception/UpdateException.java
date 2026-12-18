package com.openloom.common.exception;

public class UpdateException extends BusinessException {
    public UpdateException() {
        super("数据更新失败");
    }

    public UpdateException(String msg) {
        super("数据更新失败", msg);
    }
}
