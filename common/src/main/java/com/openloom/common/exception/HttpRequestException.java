package com.openloom.common.exception;

public class HttpRequestException extends BusinessException {
    public HttpRequestException() {
        super("http请求异常");
    }

    public HttpRequestException(String msg) {
        super("http请求异常", msg);
    }
}
