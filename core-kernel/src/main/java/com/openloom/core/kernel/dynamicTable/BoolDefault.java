package com.openloom.core.kernel.dynamicTable;

/**
 * 布尔三态：注解的 boolean 属性在反射时无法区分"默认 false"与"显式 false"，用本枚举替代
 * 显式 TRUE/FALSE 直接生效；DEFAULT 表示未指定，由解析方决定回落逻辑（如回落取 easy-query @Column 的对应属性）
 */
public enum BoolDefault {
    /**
     * 是
     */
    TRUE,
    /**
     * 否（显式指定，优先于回落值）
     */
    FALSE,
    /**
     * 未指定
     */
    DEFAULT
}
