package com.openloom.common.exception;

public class PostNotFoundException extends BusinessException {
    public PostNotFoundException() {
        super("未找到岗位");
    }

    public PostNotFoundException(Long resId) {
        super("未找到岗位", "岗位ID[" + resId + "]");
    }
}
