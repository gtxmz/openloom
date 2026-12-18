package com.openloom.core.validator;

import cn.hutool.core.util.IdcardUtil;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.annotation.valid.IdCard;
import lombok.Getter;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Result;
import org.noear.solon.validation.Validator;

public class IdCardValidator implements Validator<IdCard> {
    @Getter
    private static final IdCardValidator instance = new IdCardValidator();
    /**
     * 护照号正则：5~15 位字母数字组合且至少含 1 位字母，与前端 eleValidate.ts 的 checkIdCard 保持一致；
     * 上限 15 位避免把 18 位大陆身份证输错末位字母时误判为护照
     */
    private static final String PASSPORT_REGEX = "^(?=.*[A-Za-z])[A-Za-z0-9]{5,15}$";

    private IdCardValidator() {
    }

    @Override
    public String message(IdCard anno) {
        return "身份证号或护照号格式不正确";
    }

    @Override
    public Result<?> validateOfValue(IdCard anno, Object val, StringBuilder tmp) {
        if (val == null) {
            return Result.succeed();
        }
        if (!(val instanceof String str)) {
            return Result.failure("身份证号必须是字符串");
        }
        return validate(str);
    }

    @Override
    public Result<?> validateOfContext(Context ctx, IdCard anno, String name, StringBuilder tmp) {
        String val = ctx.param(name);
        return validate(val);
    }

    private Result<?> validate(String str) {
        if (StringUtils.isEmpty(str)) {//为空则不校验（认为校验通过）
            return Result.succeed();
        }
        //外籍人员无大陆身份证，护照号须放行
        if (str.matches(PASSPORT_REGEX)) {
            return Result.succeed();
        }
        if (!IdcardUtil.isValidCard(str)) {
            return Result.failure("身份证号或护照号格式不正确[" + str + "]");
        } else {
            return Result.succeed();
        }
    }
}
