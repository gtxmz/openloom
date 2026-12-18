package com.openloom.core.utils;

import com.openloom.common.exception.ArgumentException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 条件表达式安全校验器测试：方法调用与 @bean 引用一律拒绝（SnEL 方法调用无沙箱），
 * 正常表达式（分组括号、三元、IN 列表、含括号的字符串字面量）放行，语法错误拒绝。
 */
class ConditionExprValidatorTest {

    @Test
    void methodCallRejected() {
        assertThrows(ArgumentException.class, () -> ConditionExprValidator.assertValid("amount.compareTo(1) > 0", "t"));
        assertThrows(ArgumentException.class, () -> ConditionExprValidator.assertValid("data.get('x') != null", "t"));
        assertThrows(ArgumentException.class, () -> ConditionExprValidator.assertValid("Math.abs(-5) > 4", "t"));
    }

    @Test
    void typeExpressionRejected() {
        assertThrows(ArgumentException.class, () -> ConditionExprValidator.assertValid("T(java.lang.Math).random() > 0.5", "t"));
    }

    @Test
    void beanRefRejected() {
        assertThrows(ArgumentException.class, () -> ConditionExprValidator.assertValid("@checker.ok == true", "t"));
    }

    @Test
    void stringLiteralWithParenthesisAllowed() {
        assertDoesNotThrow(() -> ConditionExprValidator.assertValid("type == 'a(b'", "t"));
        assertDoesNotThrow(() -> ConditionExprValidator.assertValid("type == \"(A)\"", "t"));
    }

    @Test
    void groupedParenthesesAllowed() {
        assertDoesNotThrow(() -> ConditionExprValidator.assertValid("(count > 0) && (amount < 5)", "t"));
    }

    @Test
    void inListAndTernaryAllowed() {
        assertDoesNotThrow(() -> ConditionExprValidator.assertValid("type IN ['A', 'B']", "t"));
        assertDoesNotThrow(() -> ConditionExprValidator.assertValid("count > 0 ? true : false", "t"));
    }

    @Test
    void syntaxErrorRejected() {
        assertThrows(ArgumentException.class, () -> ConditionExprValidator.assertValid("count >", "t"));
        assertThrows(ArgumentException.class, () -> ConditionExprValidator.assertValid("count >> 1", "t"));
    }
}
