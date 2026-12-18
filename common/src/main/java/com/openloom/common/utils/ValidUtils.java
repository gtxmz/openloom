package com.openloom.common.utils;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.ValidException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.Nullable;
import org.noear.solon.core.handle.Result;
import org.noear.solon.validation.BeanValidateInfo;
import org.noear.solon.validation.ValidatorManager;

import java.util.Collection;

@XSlf4j
public class ValidUtils {
    /**
     * 校验对象是否符合注解中的校验要求，如果对象为null，不报错
     *
     * @param obj    要校验的对象
     * @param groups 分组
     */
    public static void check(@Nullable Object obj, @Nullable Class<?>[] groups) {
        String msg = validMsg(obj, groups);
        if (StringUtils.isNotEmpty(msg)) {
            throw new ValidException(msg);
        }
    }

    /**
     * 根据数据对象的注解校验Excel数据，报错时会指明第几行以及错误内容
     *
     * @param list   数据列表
     * @param offset 偏移量，主要是为了确保错误信息能对应到正确的行，excel批量导入时是一批一批处理的，第二批处理报错时若不指定offset则提醒的错误行的行号是错误的
     */
    @Contract(value = "null,_->fail", pure = true)
    public static void check(@Nullable Collection<?> list, int offset) {
        if (ListUtils.isEmpty(list)) {
            throw new ArgumentException("列表数据不应为null或空数组");
        }
        var iterator = list.iterator();
        StringBuilder builder = new StringBuilder();
        int i = 1 + offset;
        while (iterator.hasNext()) {
            var obj = iterator.next();
            String msg;
            if (obj == null) {
                msg = "第" + i + "行校验错误：整行为空";
            } else {
                msg = validMsg(obj, null);
            }
            if (StringUtils.isNotEmpty(msg)) {
                if (i > 1) {
                    builder.append("\n");
                }
                builder.append("第").append(i).append("行校验错误：").append(msg);
                log.error("错误行数据：{}", JsonUtils.serialize(obj));
            }
            i++;
        }
        String msg = builder.toString();
        if (StringUtils.isNotEmpty(msg)) {
            throw new ValidException(msg);
        }
    }

    public static void check(@Nullable Collection<?> list) {
        check(list, 0);
    }

    /**
     * 校验对象是否符合注解中的校验要求，如果对象为null，不报错
     *
     * @param obj 要校验的对象
     */
    public static void check(@Nullable Object obj) {
        check(obj, null);
    }

    /**
     * 校验对象是否符合注解中的校验要求，如果对象为null会报错
     *
     * @param obj    要校验的对象
     * @param groups 分组
     */
    @Contract(value = "null,_->fail", pure = true)
    public static void checkNotNull(@Nullable Object obj, Class<?>[] groups) {
        if (obj == null) {
            throw new ValidException("参数对象为null！");
        }
        check(obj, groups);
    }

    /**
     * 校验对象是否符合注解中的校验要求，如果对象为null会报错
     *
     * @param obj 要校验的对象
     */
    @Contract(value = "null->fail", pure = true)
    public static void checkNotNull(@Nullable Object obj) {
        if (obj == null) {
            throw new ValidException("参数对象为null！");
        }
        check(obj);
    }

    /**
     * 校验对象并得到其错误信息
     *
     * @param obj    对象
     * @param groups 分组
     * @return 错误信息
     */
    @Nullable
    public static String validMsg(@Nullable Object obj, @Nullable Class<?>[] groups) {
        var result = ValidatorManager.validateOfEntity(obj, groups);
        if (result.getCode() != Result.SUCCEED_CODE) {
            String msg = result.getDescription();
            if (result.getData() != null && result.getData() instanceof BeanValidateInfo info) {
                if (StringUtils.isNotEmpty(info.message)) {
                    msg = info.message;
                }
            }
            return msg;
        }
        return null;
    }
}
