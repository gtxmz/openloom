package com.openloom.core.startup;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.config.ConfigControlType;
import com.openloom.core.domain.config.SysConfigEntity;
import com.openloom.core.domain.security.RateLimitDim;
import com.openloom.core.domain.security.RateLimitScene;
import org.junit.jupiter.api.Test;
import org.noear.solon.expression.snel.SnEL;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * sys_config 种子与配置常量、限流枚举的一致性门禁（纯逻辑单测，不连库）：
 * 静态启动键与孤儿键不得进入种子；运行期 ConfigKey 必须全部入种子；动态限流键完整覆盖场景×维度叉积且默认值取自枚举；
 * 控件类型、数值边界与校验表达式对种子默认值自洽。
 */
class ConfigSeedConsistencyTest {

    private static final String SEED_FILE_NAME = "sys_config.json";

    /**
     * 仅启动期静态读取（Solon.cfg / 配置文件注入，修改需重启且不提供界面修改）的配置键，不得出现在 sys_config 种子中
     */
    private static final Set<String> STATIC_KEYS = Set.of(
            ConfigKey.VERSION,
            ConfigKey.CLUSTER_ENABLED,
            ConfigKey.CLUSTER_NODE_ID,
            ConfigKey.CLUSTER_ADVERTISE_URL,
            ConfigKey.CLUSTER_LEADER_LEASE_MS,
            ConfigKey.CLUSTER_HEARTBEAT_INTERVAL_MS,
            ConfigKey.CLUSTER_NODE_EXPIRE_FACTOR,
            ConfigKey.CLUSTER_FORWARD_PATH_PREFIX,
            ConfigKey.CLUSTER_FORWARD_MAX_HOPS,
            ConfigKey.CLUSTER_FORWARD_CONNECT_TIMEOUT_MS,
            ConfigKey.CLUSTER_FORWARD_READ_TIMEOUT_MS,
            ConfigKey.CLUSTER_FORWARD_UPLOAD_TIMEOUT_MS,
            ConfigKey.CLUSTER_PLUGIN_PREPARE_TIMEOUT_SECONDS,
            ConfigKey.CLUSTER_PLUGIN_DRAIN_TIMEOUT_SECONDS,
            ConfigKey.CLUSTER_PLUGIN_RECONCILE_SECONDS,
            ConfigKey.CLUSTER_TASK_RECONCILE_SECONDS,
            ConfigKey.CLUSTER_DYNAMIC_DATASOURCE_RECONCILE_SECONDS,
            ConfigKey.CLUSTER_DYNAMIC_DATASOURCE_SYNC_TIMEOUT_MS,
            ConfigKey.CLUSTER_EVENT_TIMEOUT_SECONDS,
            ConfigKey.CLUSTER_AR_REFRESH_SECONDS,
            ConfigKey.PLUGIN_KEEP_VERSIONS,
            ConfigKey.PLUGIN_CLEANUP_SAFE_MINUTES,
            ConfigKey.JOB_MISFIRE_WINDOW_SECONDS,
            ConfigKey.JOB_MAX_ATTEMPTS,
            ConfigKey.JOB_SCAN_SECONDS,
            ConfigKey.JOB_CLAIM_LEASE_SECONDS,
            ConfigKey.REDIS_MODE,
            ConfigKey.REDIS_IO_THREADS,
            ConfigKey.REDIS_WORKER_THREADS,
            ConfigKey.SCHEMA_SYNC_ENABLED,
            ConfigKey.PRIMARY_KEY_SYNC_ENABLED,
            ConfigKey.SEED_ENABLED,
            ConfigKey.USE_MASTER_IN_LOG,
            ConfigKey.LOG_SPILL_DIR,
            ConfigKey.LOG_EXPORT_MAX_RANGE_DAYS,
            ConfigKey.LOG_EXPORT_KEEP_HOURS,
            ConfigKey.LOG_EXPORT_TMP_DIR,
            ConfigKey.LOG_EXPORT_MAX_TOTAL_BYTES,
            ConfigKey.SERVER,
            ConfigKey.SOLON_ENV,
            ConfigKey.TOKEN_NAME,
            ConfigKey.EXCEL_MAX_BYTES,
            ConfigKey.EXCEL_MAX_ROWS,
            ConfigKey.EXCEL_MAX_ZIP_ENTRIES,
            ConfigKey.EXCEL_MAX_ENTRY_BYTES,
            ConfigKey.EXCEL_MAX_UNCOMPRESSED_BYTES,
            ConfigKey.EXCEL_MAX_EXPAND_RATIO,
            ConfigKey.EXCEL_MAX_SHARED_STRINGS,
            ConfigKey.CONFIG_FREEZE,
            ConfigKey.ID_WORKER_MIN,
            ConfigKey.ID_WORKER_MAX,
            ConfigKey.CACHE_LOCK_WAIT_SECONDS,
            ConfigKey.HTTP_MAX_RESPONSE_BYTES,
            ConfigKey.HTTP_CALL_TIMEOUT_SECONDS);

    private static Map<String, SysConfigEntity> loadSeedByKey() {
        var tableFile = SeedDataInitializer.parseTableFile(
                SeedDataInitializer.readResourceText("seed/" + SEED_FILE_NAME), SEED_FILE_NAME);
        var entityClass = SeedDataInitializer.requireAllowedEntity(
                tableFile.table(), tableFile.entity(), SEED_FILE_NAME);
        var rows = new LinkedHashMap<String, SysConfigEntity>();
        for (var entity : SeedDataInitializer.toEntities(tableFile, entityClass, SEED_FILE_NAME)) {
            var row = (SysConfigEntity) entity;
            assertTrue(rows.put(row.getKey(), row) == null, "种子键重复：" + row.getKey());
        }
        return rows;
    }

    private static Set<String> configKeyConstants() throws IllegalAccessException {
        var keys = new LinkedHashSet<String>();
        for (Field field : ConfigKey.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && Modifier.isFinal(field.getModifiers())
                    && field.getType() == String.class) {
                keys.add((String) field.get(null));
            }
        }
        return keys;
    }

    private static Set<String> rateLimitKeys() {
        var keys = new LinkedHashSet<String>();
        for (var scene : RateLimitScene.values()) {
            for (var dim : RateLimitDim.values()) {
                keys.add(ConfigKey.RATE_LIMIT_PRE + scene.getKeyName() + "." + dim.getInfix() + "-capacity");
                keys.add(ConfigKey.RATE_LIMIT_PRE + scene.getKeyName() + "." + dim.getInfix() + "-rate");
            }
        }
        return keys;
    }

    /**
     * 种子键与 ConfigKey 注册表对账：静态启动键/孤儿键不得入种子，运行期键无遗漏，限流键与场景枚举叉积一致
     */
    @Test
    void seedRuntimeKeysMatchConfigKeyRegistry() throws IllegalAccessException {
        var seedKeys = loadSeedByKey().keySet();
        var allKeys = configKeyConstants();
        var dynamicKeys = rateLimitKeys();

        for (var key : STATIC_KEYS) {
            assertTrue(allKeys.contains(key), "静态键白名单项已不在 ConfigKey 中：" + key);
            assertFalse(seedKeys.contains(key), "静态启动键不应出现在 sys_config 种子中：" + key);
        }

        // 种子中的非限流动态键 == ConfigKey 运行期键（多出即孤儿键，缺少即漏配）
        var expectedRuntime = new LinkedHashSet<>(allKeys);
        expectedRuntime.remove(ConfigKey.RATE_LIMIT_PRE);
        expectedRuntime.removeAll(STATIC_KEYS);
        var actualRuntime = new LinkedHashSet<>(seedKeys);
        actualRuntime.removeAll(dynamicKeys);
        assertEquals(expectedRuntime, actualRuntime, "种子非动态键与 ConfigKey 运行期键不一致");

        // 种子中 open-loom.ratelimit. 前缀键 == 总开关 + 场景×维度叉积（无多余拼写键）
        var expectedRateLimit = new LinkedHashSet<String>();
        expectedRateLimit.add(ConfigKey.RATE_LIMIT_ENABLED);
        expectedRateLimit.addAll(dynamicKeys);
        var actualRateLimit = new LinkedHashSet<String>();
        for (var key : seedKeys) {
            if (key.startsWith(ConfigKey.RATE_LIMIT_PRE)) {
                actualRateLimit.add(key);
            }
        }
        assertEquals(expectedRateLimit, actualRateLimit, "种子限流键与 RateLimitScene/RateLimitDim 不一致");
    }

    /**
     * 动态限流种子行：场景×维度×容量/速率全部存在，默认值取自场景枚举，且按数字控件声明边界
     */
    @Test
    void rateLimitRowsMatchSceneDefaultsAndNumericControls() {
        var rows = loadSeedByKey();
        var sorts = new LinkedHashSet<Integer>();
        int checked = 0;
        for (var scene : RateLimitScene.values()) {
            for (var dim : RateLimitDim.values()) {
                var prefix = ConfigKey.RATE_LIMIT_PRE + scene.getKeyName() + "." + dim.getInfix();
                var capacity = rows.get(prefix + "-capacity");
                var rate = rows.get(prefix + "-rate");
                assertRateLimitRow(capacity, prefix + "-capacity", BigDecimal.valueOf(scene.defaultCapacity(dim)), 0);
                assertRateLimitRow(rate, prefix + "-rate", BigDecimal.valueOf(scene.defaultRate(dim)), 2);
                assertFalse(capacity.getValue().contains("."), prefix + "-capacity 桶容量必须为整数");
                sorts.add(capacity.getSort());
                sorts.add(rate.getSort());
                checked += 2;
            }
        }
        assertEquals(72, checked, "限流场景×维度叉积行数应为 72");
        assertEquals(72, sorts.size(), "限流种子行排序值不得重复");
    }

    private static void assertRateLimitRow(SysConfigEntity row, String key, BigDecimal expectedValue, int precision) {
        assertNotNull(row, "限流种子行缺失：" + key);
        assertEquals(ConfigControlType.NUMBER, row.getControlType(), key + " 控件类型应为数字");
        assertEquals("登录认证", row.getGroup(), key + " 应归入登录认证分组");
        assertTrue(row.getBuildIn(), key + " 应为内置参数");
        assertTrue(row.getRequired(), key + " 应为必填参数");
        assertNotNull(row.getName(), key + " 缺少名称");
        assertNotNull(row.getRemark(), key + " 缺少备注");
        assertNotNull(row.getValidate(), key + " 缺少校验规则");
        assertEquals(0, new BigDecimal(row.getValue()).compareTo(expectedValue),
                key + " 默认值应与场景枚举一致");
        assertEquals(0, BigDecimal.ZERO.compareTo(row.getNumberMin()), key + " 最小值应为 0");
        assertEquals(precision, row.getNumberPrecision().intValue(), key + " 小数精度不符");
        assertEquals(1, row.getNumberStep().intValue(), key + " 步长不符");
        assertNotNull(row.getSort(), key + " 缺少排序值");
    }

    /**
     * 所有种子行的校验表达式（单行 SnEL，与 ConfigService.checkValue 同口径）对自身默认值必须通过
     */
    @Test
    void seedValidateExpressionsAcceptOwnValues() {
        for (var row : loadSeedByKey().values()) {
            assertNotNull(row.getName(), row.getKey() + " 缺少名称");
            assertNotNull(row.getGroup(), row.getKey() + " 缺少分组");
            assertNotNull(row.getControlType(), row.getKey() + " 缺少控件类型");
            assertEquals(Boolean.TRUE, row.getBuildIn(), row.getKey() + " 应为内置参数");
            assertNotNull(row.getRequired(), row.getKey() + " 缺少是否必填");
            var validate = row.getValidate();
            if (validate == null || validate.isEmpty()) {
                continue;
            }
            assertFalse(validate.contains("\n"), row.getKey() + " 校验规则应为单行 SnEL 表达式");
            var result = SnEL.eval(validate, validateContext(row.getKey(), row.getName(), row.getControlType(), row.getValue()));
            assertTrue(Boolean.TRUE.equals(result), row.getKey() + " 校验规则对自身默认值未返回 true：" + result);
        }
    }

    /**
     * 控件类型与取值形态匹配：数字有界可解析、开关为布尔串、下拉默认值在选项内、多选为 JSON 数组
     */
    @Test
    void seedRowControlsMatchValueShape() {
        for (var row : loadSeedByKey().values()) {
            var value = row.getValue();
            switch (row.getControlType()) {
                case NUMBER -> {
                    assertNotNull(row.getNumberStep(), row.getKey() + " 数字控件缺少步长");
                    assertNotNull(row.getNumberPrecision(), row.getKey() + " 数字控件缺少精度");
                    assertNotNull(row.getNumberMin(), row.getKey() + " 数字控件缺少最小值");
                    if (value == null || value.isEmpty()) {
                        assertFalse(row.getRequired(), row.getKey() + " 必填数字参数不能留空");
                        break;
                    }
                    var number = new BigDecimal(value);
                    assertTrue(number.compareTo(row.getNumberMin()) >= 0, row.getKey() + " 默认值小于最小值");
                    if (row.getNumberMax() != null) {
                        assertTrue(number.compareTo(row.getNumberMax()) <= 0, row.getKey() + " 默认值大于最大值");
                    }
                }
                case SWITCHER -> assertTrue("true".equals(value) || "false".equals(value),
                        row.getKey() + " 开关值必须为 true/false");
                case SELECT -> {
                    assertNotNull(row.getSelectOptions(), row.getKey() + " 下拉控件缺少选项");
                    assertTrue(row.getSelectOptions().stream().anyMatch(option -> option.getValue().equals(value)),
                            row.getKey() + " 默认值不在下拉选项中");
                }
                case MULTIPLE_SELECT -> {
                    assertNotNull(row.getSelectOptions(), row.getKey() + " 多选控件缺少选项声明");
                    assertNotNull(JsonUtils.deserialize(value, ArrayList.class), row.getKey() + " 值必须为 JSON 数组");
                }
                default -> {
                }
            }
        }
    }

    /**
     * 有内部上限的数字参数须声明 numberMax 并由校验表达式拒绝越界值；允许留空的参数对 null 必须放行
     */
    @Test
    void boundedNumericControlsRejectOutOfRangeValues() {
        var rows = loadSeedByKey();
        assertBoundRejected(rows.get(ConfigKey.DY_API_MAX_ROWS), 100001L);
        assertBoundRejected(rows.get(ConfigKey.DATAFLOW_ASYNC_POOL_SIZE), 257L);
        assertBoundRejected(rows.get(ConfigKey.DATAFLOW_ASYNC_QUEUE_CAPACITY), 10001L);
        assertTrue(validateAccepts(rows.get(ConfigKey.DY_API_MAX_ROWS), 100000L));
        assertTrue(validateAccepts(rows.get(ConfigKey.DATAFLOW_ASYNC_POOL_SIZE), 256L));
        assertTrue(validateAccepts(rows.get(ConfigKey.DATAFLOW_ASYNC_QUEUE_CAPACITY), 10000L));
        // 异步运行线程数允许留空（按 CPU 核数自动计算）
        assertTrue(validateAccepts(rows.get(ConfigKey.DATAFLOW_ASYNC_POOL_SIZE), null));

        var capacity = rows.get(ConfigKey.RATE_LIMIT_PRE + "login.ip-capacity");
        var rate = rows.get(ConfigKey.RATE_LIMIT_PRE + "login.ip-rate");
        assertBoundRejected(capacity, -1L);
        assertBoundRejected(capacity, 1.5d);
        assertTrue(validateAccepts(capacity, 0L));
        assertBoundRejected(rate, -0.01d);
        assertTrue(validateAccepts(rate, 0.05d));
    }

    private static void assertBoundRejected(SysConfigEntity row, Object value) {
        assertNotNull(row, "缺少种子行");
        assertFalse(validateAccepts(row, value), row.getKey() + " 应对越界值返回校验失败：" + value);
    }

    private static boolean validateAccepts(SysConfigEntity row, Object value) {
        Map<String, Object> context = new HashMap<>();
        context.put("value", value);
        context.put("key", row.getKey());
        context.put("name", row.getName());
        return Boolean.TRUE.equals(SnEL.eval(row.getValidate(), context));
    }

    /**
     * 与 ConfigService.checkValue 同口径构造校验上下文：value 按控件类型转换
     */
    private static Map<String, Object> validateContext(String key, String name,
                                                       ConfigControlType controlType, String strValue) {
        var context = new HashMap<String, Object>();
        var text = strValue == null ? "" : strValue;
        switch (controlType) {
            case NUMBER -> context.put("value", text.isEmpty() ? null
                    : (text.contains(".") ? Double.parseDouble(text) : Long.parseLong(text)));
            case SWITCHER -> context.put("value", text.isEmpty() ? null : Boolean.parseBoolean(text));
            case MULTIPLE_SELECT -> context.put("value",
                    text.isEmpty() ? text : JsonUtils.deserialize(text, ArrayList.class));
            default -> context.put("value", text);
        }
        context.put("key", key);
        context.put("name", name);
        return context;
    }
}
