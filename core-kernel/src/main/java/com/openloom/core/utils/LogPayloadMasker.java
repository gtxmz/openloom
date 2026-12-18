package com.openloom.core.utils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志查询脱敏：非超级管理员查看日志时，对请求头、URL 参数、正文与响应中的凭证类字段打码，
 * 避免持日志权限者从日志中取出他人的会话 token、接口密钥或口令横向冒用。
 */
public final class LogPayloadMasker {
    public static final String MASK = "***";

    /**
     * 命中即整值打码的字段名关键字（小写比较，包含匹配）
     */
    private static final Set<String> SENSITIVE_TOKENS = Set.of(
            "authorization", "cookie", "password", "passwd", "pwd", "secret",
            "token", "apikey", "api-key", "api_key", "accesskey", "access-key",
            "privatekey", "private-key", "sessionid", "credential");

    /**
     * json 中 key 命中敏感关键字时替换其字符串值
     */
    private static final Pattern JSON_FIELD = Pattern.compile(
            "(?i)(\"(?:[^\"\\\\]|\\\\.)*?(?:authorization|cookie|password|passwd|pwd|secret|token|api[-_]?key|access[-_]?key|private[-_]?key|session|credential)(?:[^\"\\\\]|\\\\.)*?\"\\s*:\\s*\")((?:[^\"\\\\]|\\\\.)*)(\")");
    /**
     * url 查询串 / form 报文中命中敏感关键字时替换其值
     */
    private static final Pattern FORM_FIELD = Pattern.compile(
            "(?i)((?:^|[&?])[^=&#?]*(?:password|passwd|pwd|secret|token|api[-_]?key|access[-_]?key|session|credential)[^=&#?]*=)([^&#]*)");

    private LogPayloadMasker() {
    }

    /**
     * 字段名是否属于凭证类
     */
    public static boolean isSensitiveName(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        var lower = name.toLowerCase(Locale.ROOT);
        for (var token : SENSITIVE_TOKENS) {
            if (lower.contains(token)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 对请求头/响应头脱敏，敏感头的所有值替换为 ***
     */
    public static Map<String, List<String>> maskHeaders(Map<String, List<String>> headers) {
        if (headers == null || headers.isEmpty()) {
            return headers;
        }
        var masked = new LinkedHashMap<String, List<String>>(headers.size());
        headers.forEach((name, values) -> {
            if (!isSensitiveName(name)) {
                masked.put(name, values);
                return;
            }
            var size = values == null ? 1 : values.size();
            var replaced = new ArrayList<String>(Math.max(size, 1));
            for (int i = 0; i < Math.max(size, 1); i++) {
                replaced.add(MASK);
            }
            masked.put(name, replaced);
        });
        return masked;
    }

    /**
     * 对文本（json、查询串或表单）中的凭证字段值打码，null 原样返回
     */
    public static String maskText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        var jsonMatcher = JSON_FIELD.matcher(text);
        var result = new StringBuffer(text.length());
        while (jsonMatcher.find()) {
            jsonMatcher.appendReplacement(result, Matcher.quoteReplacement(jsonMatcher.group(1) + MASK + jsonMatcher.group(3)));
        }
        jsonMatcher.appendTail(result);
        var formMatcher = FORM_FIELD.matcher(result.toString());
        var formResult = new StringBuffer(result.length());
        while (formMatcher.find()) {
            formMatcher.appendReplacement(formResult, Matcher.quoteReplacement(formMatcher.group(1) + MASK));
        }
        formMatcher.appendTail(formResult);
        return formResult.toString();
    }
}
