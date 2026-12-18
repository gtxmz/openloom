package com.openloom.core.validator;

import cn.hutool.core.util.ReUtil;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.annotation.valid.PhoneNumber;
import lombok.Getter;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Result;
import org.noear.solon.validation.Validator;

/**
 * PhoneNumber的校验器实现类
 */
public class PhoneNumberValidator implements Validator<PhoneNumber> {
    @Getter
    private static final PhoneNumberValidator instance = new PhoneNumberValidator();

    private PhoneNumberValidator() {
    }

    @Override
    public String message(PhoneNumber anno) {
        return "手机号格式不正确";
    }

    @Override
    public Result<?> validateOfValue(PhoneNumber anno, Object val, StringBuilder tmp) {
        //为null不判断
        if (val == null) {
            return Result.succeed();
        }
        if (!(val instanceof String str)) {
            return Result.failure("手机号必须是字符串");
        }
        //为空字符串不判断
        if (StringUtils.isEmpty(str)) {
            return Result.succeed();
        }
        if (verifyFailed(str)) {
            return Result.failure("手机号格式不正确");
        } else {
            return Result.succeed();
        }
    }

    @Override
    public Result<?> validateOfContext(Context ctx, PhoneNumber anno, String name, StringBuilder tmp) {
        String val = ctx.param(name);
        //为空不判断
        if (StringUtils.isEmpty(val)) {
            return Result.succeed();
        }
        if (verifyFailed(val)) {
            return Result.failure("手机号格式不正确");
        } else {
            return Result.succeed();
        }
    }

    private boolean verifyFailed(String val) {
        try {
            return !ReUtil.isMatch("^1\\d{10}$", val);
        } catch (Exception ex) {
            return true;
        }
    }
}
