package com.openloom.common.jsonpath.util;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * JS 风格正则解析（`/body/flags`，支持 i/m/s/g）。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public final class RegexUtil {
    private static final Map<String, Pattern> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(512, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Pattern> eldest) {
                    return size() > 512;
                }
            });

    private RegexUtil() {
    }

    public static Pattern parse(String jsRegex) {
        return CACHE.computeIfAbsent(jsRegex, RegexUtil::doParse);
    }

    private static Pattern doParse(String jsRegex) {
        if (!jsRegex.startsWith("/") || !jsRegex.contains("/")) {
            return Pattern.compile(jsRegex);
        }

        int lastSlashIndex = jsRegex.lastIndexOf('/');
        String regexBody = jsRegex.substring(1, lastSlashIndex);
        String flags = jsRegex.substring(lastSlashIndex + 1);

        int javaFlags = 0;
        for (char flag : flags.toCharArray()) {
            switch (flag) {
                case 'i':
                    javaFlags |= Pattern.CASE_INSENSITIVE;
                    break;
                case 'm':
                    javaFlags |= Pattern.MULTILINE;
                    break;
                case 's':
                    javaFlags |= Pattern.DOTALL;
                    break;
                case 'g':
                    break;
                default:
                    throw new IllegalArgumentException("Unsupported flag: " + flag);
            }
        }

        return Pattern.compile(regexBody, javaFlags);
    }
}