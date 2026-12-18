package com.openloom.common.jsonpath.util;

/**
 * 切片区间工具。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public final class RangeUtil {
    private RangeUtil() {
    }

    /**
     * 计算切片边界（正值 step 按 [lower, upper) 递增；负值 step 从 upper 起递减）。
     */
    public static Bounds boundsOf(int start, int end, int step, int size) {
        int lower;
        int upper;
        if (step >= 0) {
            lower = Math.clamp(start, 0, size);
            upper = Math.clamp(end, 0, size);
        } else {
            upper = Math.clamp(start, -1, size - 1);
            lower = Math.clamp(end, -1, size - 1);
        }
        return new Bounds(lower, upper);
    }

    /**
         * 切片边界。
         */
        public record Bounds(int lower, int upper) {

    }
}