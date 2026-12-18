package com.openloom.common.exception;


public class TypeConvertException extends BusinessException {
    public TypeConvertException() {
        super("类型转换失败");
    }

    public TypeConvertException(String msg) {
        super("类型转换失败", msg);
    }
}
