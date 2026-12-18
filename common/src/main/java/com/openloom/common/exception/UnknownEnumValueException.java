package com.openloom.common.exception;

public class UnknownEnumValueException extends BusinessException {
    public UnknownEnumValueException() {
        super("未知枚举值");
    }

    public UnknownEnumValueException(String msg) {
        super("未知枚举值", msg);
    }
}
