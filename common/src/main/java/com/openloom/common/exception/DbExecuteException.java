package com.openloom.common.exception;

public class DbExecuteException extends BusinessException {
    public DbExecuteException() {
        super("数据库执行失败，影响行数与预期不一致");
    }

    public DbExecuteException(String msg) {
        super("数据库执行失败", msg);
    }
}
