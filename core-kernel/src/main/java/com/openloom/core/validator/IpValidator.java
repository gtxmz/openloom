package com.openloom.core.validator;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.annotation.valid.IP;
import lombok.Getter;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Result;
import org.noear.solon.validation.Validator;

import java.net.InetAddress;
import java.util.regex.Pattern;

public class IpValidator implements Validator<IP> {
    @Getter
    private static final IpValidator instance = new IpValidator();

    /**
     * IPv4点分十进制字面量正则
     */
    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$");

    /**
     * IPv6字面量正则（含完整形式、压缩形式、IPv4映射地址）
     */
    private static final Pattern IPV6_PATTERN = Pattern.compile(
            "^(([0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}"
                    + "|([0-9a-fA-F]{1,4}:){1,7}:"
                    + "|([0-9a-fA-F]{1,4}:){1,6}:[0-9a-fA-F]{1,4}"
                    + "|([0-9a-fA-F]{1,4}:){1,5}(:[0-9a-fA-F]{1,4}){1,2}"
                    + "|([0-9a-fA-F]{1,4}:){1,4}(:[0-9a-fA-F]{1,4}){1,3}"
                    + "|([0-9a-fA-F]{1,4}:){1,3}(:[0-9a-fA-F]{1,4}){1,4}"
                    + "|([0-9a-fA-F]{1,4}:){1,2}(:[0-9a-fA-F]{1,4}){1,5}"
                    + "|[0-9a-fA-F]{1,4}:((:[0-9a-fA-F]{1,4}){1,6})"
                    + "|:((:[0-9a-fA-F]{1,4}){1,7}|:)"
                    + "|fe80:(:[0-9a-fA-F]{0,4}){0,4}%[0-9a-zA-Z]+"
                    + "|::(ffff(:0{1,4})?:)?((25[0-5]|(2[0-4]|1?\\d)?\\d)\\.){3}(25[0-5]|(2[0-4]|1?\\d)?\\d)"
                    + "|([0-9a-fA-F]{1,4}:){1,4}:((25[0-5]|(2[0-4]|1?\\d)?\\d)\\.){3}(25[0-5]|(2[0-4]|1?\\d)?\\d))$");

    private IpValidator() {
    }

    @Override
    public String message(IP anno) {
        return "IP地址格式不正确";
    }

    @Override
    public Result<?> validateOfValue(IP anno, Object val, StringBuilder tmp) {
        //为null不判断
        if(val == null){
            return Result.succeed();
        }
        if (!(val instanceof String str)) {
            return Result.failure("IP地址必须是字符串");
        }
        //为空字符串不判断
        if(StringUtils.isEmpty(str)){
            return Result.succeed();
        }
        if(verifyFailed(str)){
            return Result.failure("IP地址格式不正确");
        }else {
            return Result.succeed();
        }
    }

    @Override
    public Result<?> validateOfContext(Context ctx, IP anno, String name, StringBuilder tmp) {
        String val = ctx.param(name);
        //为空不判断
        if(StringUtils.isEmpty(val)){
            return Result.succeed();
        }
        if (verifyFailed(val)) {
            return Result.failure("IP地址格格式不正确");
        } else {
            return Result.succeed();
        }
    }

    public boolean verifyFailed(String val) {
        // IP字面量正则校验，确保域名无法通过校验
        if (!IPV4_PATTERN.matcher(val).matches() && !IPV6_PATTERN.matcher(val).matches()) {
            return true;
        }
        try {
            var address = InetAddress.getByName(val);
            return false;
        } catch (Throwable ignore) {
            return true;
        }
    }
}
