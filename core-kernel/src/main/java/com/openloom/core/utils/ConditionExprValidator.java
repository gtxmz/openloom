package com.openloom.core.utils;

import com.openloom.common.exception.ArgumentException;
import org.noear.solon.expression.exception.CompilationException;
import org.noear.solon.expression.snel.SnEL;

/**
 * 条件表达式安全校验器：词法扫描 + 语法解析双重检查。
 * <p>
 * 供工作流条件分支等"用户可写表达式"场景在保存、发布与求值前统一调用：
 * SnEL 的方法调用无沙箱约束（可经 {@code 'x'.getClass().forName(...)} 等链触达任意类），
 * 词法扫描拒绝方法调用与 @bean 引用，从语法层面封堵逃逸路径；
 * 语法解析复用 SnEL 求值缓存（cached=true），命中后求值不再重复解析。
 */
public final class ConditionExprValidator {

    /**
     * 工具类私有构造
     */
    private ConditionExprValidator() {
    }

    /**
     * 校验条件表达式：不得含方法调用/@bean 引用，且须是合法 SnEL 表达式
     *
     * @param expression 条件表达式（调用方保证非空）
     * @param location   出错位置描述（如"条件节点[审批]分支[A类订单]"），作为报错前缀
     * @throws ArgumentException 表达式含被禁语法或解析失败时抛出
     */
    public static void assertValid(String expression, String location) {
        assertNoMethodCall(expression, location);
        try {
            SnEL.parse(expression, true);
        } catch (CompilationException e) {
            throw new ArgumentException(location + "表达式语法错误: " + e.getMessage());
        }
    }

    /**
     * 词法扫描：拒绝方法调用与 @bean 引用；跳过单/双引号字符串字面量（SnEL 字符串无转义）
     *
     * @param expression 条件表达式
     * @param location   出错位置描述（作为报错前缀）
     * @throws ArgumentException 命中被禁语法时抛出
     */
    private static void assertNoMethodCall(String expression, String location) {
        char quote = 0;
        for (int i = 0; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '@') {
                throw new ArgumentException(location + "表达式不支持 @bean 引用");
            } else if (c == '(' && isCallContext(expression, i)) {
                throw new ArgumentException(location + "表达式不支持方法调用（含 T(...)、对象方法），请改用比较、逻辑与字段访问");
            }
        }
    }

    /**
     * 判断左括号是否处于调用上下文：其前一非空白字符为标识符字符、右括号、右方括号或引号
     *
     * @param expression 条件表达式
     * @param parenIndex 左括号下标
     * @return true=处于调用上下文（疑似方法调用）
     */
    private static boolean isCallContext(String expression, int parenIndex) {
        for (int i = parenIndex - 1; i >= 0; i--) {
            char c = expression.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == ')' || c == ']' || c == '\'' || c == '"';
        }
        return false;
    }
}
