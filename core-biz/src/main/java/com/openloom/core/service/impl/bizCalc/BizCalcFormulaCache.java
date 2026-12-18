package com.openloom.core.service.impl.bizCalc;

import com.openloom.core.utils.ConditionExprValidator;
import org.noear.solon.expression.Expression;
import org.noear.solon.expression.snel.SnEL;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 计算字段公式的编译缓存：同一表达式文本只做一次合法性校验与 AST 解析，
 * 读时计算往返回的是已编译表达式，避免每行每字段重复 parse
 */
final class BizCalcFormulaCache {

    private static final int MAX_CACHED = 256;
    private static final Map<String, Expression<Object>> CACHE = new ConcurrentHashMap<>();

    private BizCalcFormulaCache() {
    }

    @SuppressWarnings("unchecked")
    static Expression<Object> compile(String expression, String label) {
        var cached = CACHE.get(expression);
        if (cached != null) {
            return cached;
        }
        ConditionExprValidator.assertValid(expression, label);
        Expression<Object> parsed = (Expression<Object>) SnEL.parse(expression);
        if (CACHE.size() >= MAX_CACHED) {
            CACHE.clear();
        }
        CACHE.put(expression, parsed);
        return parsed;
    }
}
