package com.openloom.core.interceptor;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.BeanUtils;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * 锁注解占位符解析：把 key / name 中的 ${userId}、${user.id} 等占位符按方法入参解析为实际值
 */
public final class LockKeyResolver {
    /**
     * 占位符匹配正则（规则同 @Lock 与 @DbLock 编译期校验）
     */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([a-z]|[A-Z]|\\d|\\.)+}");

    private LockKeyResolver() {
    }

    /**
     * 解析文本中的占位符，支持从入参对象多级读取属性（如 user.id）
     *
     * @param text           原始文本（锁 key 或业务名）
     * @param args           方法入参映射（Invocation.argsAsMap()）
     * @param annotationName 注解显示名，用于异常提示，如 "@Lock" / "@DbLock"
     * @return 解析后的文本
     */
    public static String resolve(String text, Map<String, Object> args, String annotationName) {
        if (text == null || !text.contains("${")) {
            return text;
        }
        var matcher = PLACEHOLDER.matcher(text);
        var resolved = new StringBuilder();
        int lastIndex = 0;
        while (matcher.find()) {
            resolved.append(text, lastIndex, matcher.start());
            lastIndex = matcher.end();
            //例：{userId} {user.id}
            var match = matcher.group();
            //例：userId user.id
            var names = match.substring(2, match.length() - 1).split("\\.");
            //以下是处理循环读取属性的逻辑例如user.id则需要从user对象中读取id属性，支持多级读取
            int i = 0;
            Object lastValue = null;
            while (i < names.length) {
                var arg = names[i];
                if (i == 0) {
                    //从入参中读取变量
                    if (!args.containsKey(arg)) {
                        throw new ArgumentException(String.format("%s注解中引用的参数[%s]在入参中不存在", annotationName, arg));
                    }
                    lastValue = args.get(arg);
                } else if (lastValue != null) {
                    lastValue = BeanUtils.getFieldValue(lastValue, arg);
                }
                i++;
            }
            if (lastValue == null) {
                throw new ArgumentException(String.format("%s注解key中的占位符[%s]解析结果为null，无法生成锁的key", annotationName, match));
            }
            resolved.append(lastValue);
        }
        resolved.append(text, lastIndex, text.length());
        return resolved.toString();
    }
}
