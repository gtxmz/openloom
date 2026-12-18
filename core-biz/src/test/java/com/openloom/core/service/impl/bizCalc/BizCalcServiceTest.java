package com.openloom.core.service.impl.bizCalc;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.core.domain.bizCalc.BizCalcConfig;
import com.openloom.core.domain.bizCalc.BizCalcFieldDef;
import com.openloom.core.domain.bizCalc.BizCalcTrialSnapshot;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizCalc.BizCalcService;

/**
 * 字段计算内核钉子：钉住「结果归一化口径（精度/舍入/空值策略）」「公式变量识别」
 * 「依赖排序与循环检测」与「试算差异确认（611）」四类纯逻辑。
 *
 * <p>这些逻辑不依赖注入的资源（数据服务/缓存等），因此直接对服务实例调用私有方法，
 * 避免为纯函数引入容器上下文。</p>
 */
class BizCalcServiceTest {
    /**
     * 被测服务（仅使用不依赖注入字段的私有方法）
     */
    private final BizCalcService service = allocate();

    /**
     * 绕开 BaseService 构造函数创建服务实例（构造函数会向 Solon 容器取数据源，纯逻辑用例无需容器）
     *
     * @return 未注入任何依赖的服务实例
     */
    private static BizCalcService allocate() {
        return UnsafeAllocator.allocate(BizCalcService.class);
    }

    /**
     * 构造计算定义
     *
     * @param key     字段键
     * @param type    字段类型
     * @param calcType 计算方式
     * @param scale   字段小数位
     * @param config  计算配置
     * @return 计算定义
     */
    private static BizCalcFieldDef def(String key, String type, String calcType, Integer scale, BizCalcConfig config) {
        return new BizCalcFieldDef(key, key, type, calcType, "MATERIALIZED", scale, config);
    }

    /**
     * 反射调用无参依赖的私有方法
     *
     * @param target     目标实例
     * @param name       方法名
     * @param paramTypes 参数类型
     * @param args       实参
     * @return 方法返回值
     */
    private static Object call(BizCalcService target, String name, Class<?>[] paramTypes, Object... args) {
        try {
            Method method = BizCalcService.class.getDeclaredMethod(name, paramTypes);
            method.setAccessible(true);
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            var cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(cause);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 归一化入口（对私有方法归一化）
     *
     * @param field 计算定义
     * @param raw   原始值
     * @return 归一化值
     */
    private Object normalize(BizCalcFieldDef field, Object raw) {
        return call(service, "normalizeValue", new Class<?>[]{BizCalcFieldDef.class, Object.class}, field, raw);
    }

    @Test
    void decimalNormalizedByFieldScale() {
        var field = def("amount", "DECIMAL", BizQueryConstants.CALC_FORMULA, 2, new BizCalcConfig());
        var value = (BigDecimal) normalize(field, 12.34567);
        assertEquals(new BigDecimal("12.35"), value);
    }

    @Test
    void decimalPrecisionAndRoundingFromConfig() {
        var config = new BizCalcConfig();
        config.setPrecision(0);
        config.setRounding(RoundingMode.DOWN.name());
        var field = def("amount", "DECIMAL", BizQueryConstants.CALC_FORMULA, 2, config);
        assertEquals(new BigDecimal("12"), normalize(field, new BigDecimal("12.99")));
    }

    @Test
    void decimalWithoutPrecisionFallsBackToTwo() {
        var field = def("amount", "DECIMAL", BizQueryConstants.CALC_FORMULA, null, new BizCalcConfig());
        assertEquals(new BigDecimal("1.01"), normalize(field, new BigDecimal("1.005")));
    }

    @Test
    void integerNormalizedToLong() {
        var field = def("qty", "INTEGER", BizQueryConstants.CALC_FORMULA, null, new BizCalcConfig());
        assertEquals(3L, normalize(field, new BigDecimal("2.5")));
    }

    @Test
    void emptyKeepsNullByDefault() {
        var field = def("amount", "DECIMAL", BizQueryConstants.CALC_FORMULA, 2, new BizCalcConfig());
        assertNull(normalize(field, " "));
    }

    @Test
    void emptyPolicyZeroFillsByType() {
        var config = new BizCalcConfig();
        config.setEmptyPolicy("ZERO");
        assertEquals(BigDecimal.ZERO, normalize(def("amount", "DECIMAL", BizQueryConstants.CALC_FORMULA, 2, config), null));
        assertEquals(0L, normalize(def("qty", "INTEGER", BizQueryConstants.CALC_FORMULA, null, config), null));
        assertEquals(Boolean.FALSE, normalize(def("flag", "BOOLEAN", BizQueryConstants.CALC_FORMULA, null, config), null));
        assertEquals("", normalize(def("memo", "TEXT", BizQueryConstants.CALC_FORMULA, null, config), null));
    }

    @Test
    void dateTimeFormattedConsistently() {
        var field = def("at", "DATETIME", BizQueryConstants.CALC_FORMULA, null, new BizCalcConfig());
        assertEquals("2026-10-27 08:05:06", normalize(field, LocalDateTime.of(2026, 10, 27, 8, 5, 6)));
    }

    @Test
    void nonNumericResultRejected() {
        var field = def("amount", "DECIMAL", BizQueryConstants.CALC_FORMULA, 2, new BizCalcConfig());
        assertThrows(ArgumentException.class, () -> normalize(field, "abc"));
    }

    @Test
    void formulaVariablesSkipReservedAndBuiltins() {
        var expression = "qty * price + 1 > 0 and true and $user == userName";
        @SuppressWarnings("unchecked")
        var variables = (Set<String>) call(service, "formulaVariables", new Class<?>[]{String.class}, expression);
        assertEquals(Set.of("qty", "price"), variables);
    }

    @Test
    void dependencySortedBeforeDependents() {
        var base = new BizCalcConfig();
        base.setExpression("qty * price");
        var derivedConfig = new BizCalcConfig();
        derivedConfig.setExpression("amount * taxRate");
        var defs = new java.util.ArrayList<BizCalcFieldDef>();
        //故意乱序：依赖方在前
        defs.add(def("total", "DECIMAL", BizQueryConstants.CALC_FORMULA, 2, derivedConfig));
        defs.add(def("amount", "DECIMAL", BizQueryConstants.CALC_FORMULA, 2, base));
        @SuppressWarnings("unchecked")
        var ordered = (List<BizCalcFieldDef>) call(service, "sortByDependency", new Class<?>[]{List.class}, defs);
        assertEquals(List.of("amount", "total"), ordered.stream().map(BizCalcFieldDef::fieldKey).toList());
    }

    @Test
    void dependencyCycleRejectedWithPath() {
        var first = new BizCalcConfig();
        first.setExpression("b + 1");
        var second = new BizCalcConfig();
        second.setExpression("a + 1");
        var defs = List.of(
                def("a", "DECIMAL", BizQueryConstants.CALC_FORMULA, 2, first),
                def("b", "DECIMAL", BizQueryConstants.CALC_FORMULA, 2, second));
        var error = assertThrows(ArgumentException.class,
                () -> call(service, "sortByDependency", new Class<?>[]{List.class}, defs));
        assertTrue(error.getMessage().contains("循环依赖"), error.getMessage());
        assertTrue(error.getMessage().contains("a → b → a"), error.getMessage());
    }

    /**
     * 注入只读缓存（试算快照读取）
     *
     * @param snapshot 快照（null 表示缓存未命中）
     */
    private void injectCache(BizCalcTrialSnapshot snapshot) {
        ICacheService cache = (ICacheService) Proxy.newProxyInstance(
                ICacheService.class.getClassLoader(),
                new Class<?>[]{ICacheService.class},
                (proxy, method, args) -> "get".equals(method.getName()) ? snapshot : null);
        try {
            var field = BizCalcService.class.getDeclaredField("cacheService");
            field.setAccessible(true);
            field.set(service, cache);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 构造试算快照
     *
     * @param values 试算值
     * @return 快照
     */
    private static BizCalcTrialSnapshot snapshotOf(Map<String, Object> values) {
        var snapshot = new BizCalcTrialSnapshot();
        snapshot.setValues(new LinkedHashMap<>(values));
        return snapshot;
    }

    @Test
    void identicalValuesPassDiffCheck() {
        injectCache(snapshotOf(Map.of("amount", new BigDecimal("12.35"))));
        var computed = new LinkedHashMap<String, Object>();
        computed.put("amount", new BigDecimal("12.35"));
        call(service, "assertNoDiff", new Class<?>[]{String.class, String.class, Map.class}, "token", null, computed);
    }

    @Test
    void diffRejectedWith611AndPayload() {
        injectCache(snapshotOf(Map.of("amount", new BigDecimal("12.35"))));
        var computed = new LinkedHashMap<String, Object>();
        computed.put("amount", new BigDecimal("13.00"));
        var error = assertThrows(BusinessException.class,
                () -> call(service, "assertNoDiff", new Class<?>[]{String.class, String.class, Map.class},
                        "token", null, computed));
        assertEquals(BizQueryConstants.ERR_CALC_DIFF, error.getCode());
        assertTrue(error.getMsg().contains("amount"), error.getMsg());
        assertTrue(error.getMsg().contains("12.35"), error.getMsg());
    }

    @Test
    void confirmedTokenSkipsDiffCheck() {
        injectCache(snapshotOf(Map.of("amount", new BigDecimal("12.35"))));
        var computed = new LinkedHashMap<String, Object>();
        computed.put("amount", new BigDecimal("13.00"));
        call(service, "assertNoDiff", new Class<?>[]{String.class, String.class, Map.class},
                "token", "confirm", computed);
    }

    @Test
    void missingSnapshotSkipsDiffCheck() {
        injectCache(null);
        var computed = new LinkedHashMap<String, Object>();
        computed.put("amount", new BigDecimal("13.00"));
        call(service, "assertNoDiff", new Class<?>[]{String.class, String.class, Map.class}, "token", null, computed);
    }
}
