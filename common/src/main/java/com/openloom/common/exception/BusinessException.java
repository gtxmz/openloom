package com.openloom.common.exception;

import com.openloom.common.utils.StringUtils;
import lombok.Getter;
import lombok.Setter;

/**
 * 普通的异常，用于提醒用户，比如：参数错误，权限不足，资源不存在等，这类异常在日志文件中不记录为error，并且不打印堆栈信息，只记录message信息
 */
@Getter
@Setter
public class BusinessException extends RuntimeException {
    protected Integer code;
    protected String msg;
    protected String title;

    public BusinessException() {
        super("服务器异常");
        this.code = 500;
        this.msg = "服务器异常";
    }

    public BusinessException(Throwable e) {
        super("服务器异常", e);
        this.code = 500;
        this.msg = "服务器异常";
    }

    public BusinessException(String title, String msg) {
        super(msg);
        this.code = 500;
        this.msg = msg;
        this.title = title;
    }

    public BusinessException(String msg) {
        super(msg);
        this.code = 500;
        this.msg = msg;
    }

    public BusinessException(String msg, RuntimeException e) {
        super(msg, e);
        this.code = 500;
        this.msg = msg;
    }

    public BusinessException(String msg, Object... arguments) {
        super(StringUtils.format(msg, arguments));
        this.code = 500;
        this.msg = StringUtils.format(msg, arguments);
    }

    public BusinessException(Integer code, String msg, Object... arguments) {
        super(StringUtils.format(msg, arguments));
        this.code = code;
        this.msg = StringUtils.format(msg, arguments);
    }

    public BusinessException(Integer code, String msg, RuntimeException e) {
        super(msg, e);
        this.code = code;
        this.msg = msg;
    }
}
