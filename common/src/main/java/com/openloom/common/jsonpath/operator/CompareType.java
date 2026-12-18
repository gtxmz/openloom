package com.openloom.common.jsonpath.operator;

import lombok.Getter;

/**
 * 比较类型。
 *
 */
public enum CompareType {
    NEQ("!=", false),
    GT(">", false),
    LT("<", false),

    EQ("==", true),
    GTE(">=", true),
    LTE("<=", true);

    @Getter
    private final String code;
    private final boolean hasEq;

    CompareType(String code, boolean hasEq) {
        this.code = code;
        this.hasEq = hasEq;
    }

    public boolean hasEq() {
        return hasEq;
    }
}