package com.openloom.common.exception;

public class UserNotFoundException extends BusinessException {
    public UserNotFoundException() {
        super("未找到用户");
    }

    public UserNotFoundException(Long userId) {
        super("未找到用户", "用户ID[" + userId + "]");
    }
}
