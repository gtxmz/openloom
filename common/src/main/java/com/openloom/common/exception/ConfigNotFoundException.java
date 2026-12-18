package com.openloom.common.exception;

public class ConfigNotFoundException extends BusinessException {
    public ConfigNotFoundException() {
        super("缺失配置项");
    }

    public ConfigNotFoundException(String configKey) {
        super("缺失配置项", configKey);
    }
}
