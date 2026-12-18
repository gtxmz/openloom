package com.openloom.common.exception;

public class ResNotFoundException extends BusinessException {
    public ResNotFoundException() {
        super("未找到资源");
    }

    public ResNotFoundException(Long resId) {
        super("未找到资源", "资源ID[" + resId + "]");
    }
}
