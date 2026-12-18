package com.openloom.common.jsonpath.util;

import com.openloom.common.jsonpath.QueryContext;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * 聚合函数数值工具。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public final class MathUtil {
    private MathUtil() {
    }

    /**
     * 从参数节点（节点列表）收集数字。
     *
     * <p>多值上下文：收集列表中各数字节点；
     * 单值上下文：参数列表恰有一个节点时，若为数组取其数字元素，若为数字取该值。</p>
     */
    public static List<Double> getDoubleList(QueryContext ctx, JsonNode arg0) {
        List<Double> doubleList = new ArrayList<>();

        if (ctx.isMultiple()) {
            for (JsonNode n1 : arg0) {
                if (n1.isNumber()) {
                    doubleList.add(n1.asDouble());
                }
            }
        } else {
            if (arg0.size() == 1) {
                JsonNode node = arg0.get(0);

                if (node.isArray()) {
                    for (JsonNode n1 : node) {
                        if (n1.isNumber()) {
                            doubleList.add(n1.asDouble());
                        }
                    }
                }

                if (node.isNumber()) {
                    doubleList.add(node.asDouble());
                }
            }
        }

        return doubleList;
    }

    public static double calculateMean(List<Double> data) {
        double sum = 0.0;
        for (double num : data) {
            sum += num;
        }
        return sum / data.size();
    }

    /**
     * 总体标准差。
     */
    public static double calculateStdDev(List<Double> data) {
        if (data == null || data.isEmpty()) {
            return Double.NaN;
        }

        double mean = calculateMean(data);

        double sumOfSquaredDifferences = 0.0;
        for (double num : data) {
            sumOfSquaredDifferences += Math.pow(num - mean, 2);
        }

        double variance = sumOfSquaredDifferences / data.size();

        return Math.sqrt(variance);
    }

    }