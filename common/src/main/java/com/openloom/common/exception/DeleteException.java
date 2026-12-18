package com.openloom.common.exception;

public class DeleteException extends BusinessException {
    public DeleteException() {
        super("数据删除失败");
    }

    public DeleteException(String msg) {
        super("数据删除失败", msg);
    }
}
