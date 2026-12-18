package com.openloom.common.exception;

public class BeanException extends BusinessException {
    public BeanException() {
        super("Bean异常");
    }

    public BeanException(String msg) {
        super("Bean异常", msg);
    }
}
