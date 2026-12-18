package com.openloom.core.kernel.common;


import com.openloom.common.constant.HttpStatus;
import lombok.Getter;
import lombok.ToString;


/**
 * 框架默认接口返回格式
 */
@Getter
@ToString
public class ApiResult {
    private int code = 200;
    private String title = null;
    private String msg = null;
    private Object data = null;

    public ApiResult() {
    }

    public ApiResult(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }

    public ApiResult(int code, String msg, Object data) {
        this.code = code;
        this.msg = msg;
        this.data = data;
    }

    public ApiResult(int code, String title, String msg, Object data) {
        this.code = code;
        this.title = title;
        this.msg = msg;
        this.data = data;
    }

    public static ApiResult ok() {
        return ok(null);
    }

    public static ApiResult ok(String msg) {
        return ok(msg, null);
    }

    public static ApiResult ok(Object data) {
        return ok("操作成功", data);
    }

    public static ApiResult ok(String msg, Object result) {
        return new ApiResult(HttpStatus.SUCCESS, msg, result);
    }

    public static ApiResult error() {
        return error("操作失败！");
    }

    public static ApiResult error(String msg) {
        return error(msg, null);
    }

    public static ApiResult error(String msg, Object result) {
        return new ApiResult(HttpStatus.ERROR, msg, result);
    }
}
