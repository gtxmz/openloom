package com.openloom.dataflow.engine.node.builtin;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * 数值归一化工具：把各类 Number 精确转为 BigDecimal（按类型分支，避免逐值字符串解析）。
 *
 * @since 0.0.1
 */
final class Numbers {

    private Numbers() {
    }

    /**
     * 精确转换 Number 为 BigDecimal（整数与 BigDecimal 不走浮点，保留精度）
     *
     * @param number 数值
     * @return BigDecimal
     */
    static BigDecimal decimalOf(Number number) {
        if (number instanceof BigDecimal decimal) {
            return decimal;
        }
        if (number instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (number instanceof Long || number instanceof Integer
                || number instanceof Short || number instanceof Byte) {
            return BigDecimal.valueOf(number.longValue());
        }
        if (number instanceof Double) {
            return BigDecimal.valueOf(number.doubleValue());
        }
        if (number instanceof Float f) {
            // 与 new BigDecimal(float.toString()) 同口径：先转 double 会引入浮点噪声
            return new BigDecimal(f.toString());
        }
        return new BigDecimal(number.toString());
    }
}
