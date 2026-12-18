package com.openloom.core.config;

import com.openloom.core.annotation.valid.IP;
import com.openloom.core.annotation.valid.IdCard;
import com.openloom.core.annotation.valid.PhoneNumber;
import com.openloom.core.validator.IpValidator;
import com.openloom.core.validator.IdCardValidator;
import com.openloom.core.validator.PhoneNumberValidator;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.validation.ValidatorManager;

/**
 * 注册自定义的校验注解的校验器实现类到校验管理器
 */
@Configuration
@XSlf4j
public class ValidConfig {
    @Bean
    public void register() {
        ValidatorManager.register(PhoneNumber.class, PhoneNumberValidator.getInstance());
        ValidatorManager.register(IdCard.class, IdCardValidator.getInstance());
        ValidatorManager.register(IP.class, IpValidator.getInstance());
    }
}
