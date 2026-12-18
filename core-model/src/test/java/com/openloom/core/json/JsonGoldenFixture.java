package com.openloom.core.json;

import com.openloom.common.annotation.JsonField;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内部 JSON 序列化基线夹具：覆盖数字、日期时间、枚举、null、空集合、字段顺序与注解语义。
 *
 * <p>golden 由 snack4 生成（迁移前），Jackson 实现需逐字符相等。</p>
 *
 */
public final class JsonGoldenFixture {

    private JsonGoldenFixture() {
    }

    /**
     * 固定时间戳，避免 golden 随运行时间变化。
     */
    public static final long MILLIS = 1700000000123L;

    /**
     * 枚举样本。
     */
    public enum Color {
        RED, GREEN
    }

    /**
     * 注解语义样本（中性注解，golden 于迁移前由 snack4 生成）。
     */
    public static class Pojo {
        @JsonField(encode = false)
        public Long secret = 999L;

        @JsonField(name = "display_name")
        public String displayName = "shown";

        @JsonField(format = "yyyy-MM-dd HH:mm:ss.SSS")
        public Date created = new Date(MILLIS);

        public Long id = 1L;

        public String name = "pojo";
    }

    /**
     * 全部夹具（有序）。
     */
    public static Map<String, Object> all() {
        Map<String, Object> fixtures = new LinkedHashMap<>();
        fixtures.put("scalars", map("intVal", 1, "strVal", "x", "boolVal", true, "nullVal", null));
        fixtures.put("longs", map("big", 1234567890123456789L, "small", 5L, "intVal", 42));
        fixtures.put("decimals", map("price", new BigDecimal("8.95"),
                "wide", new BigDecimal("12345678901234567890.12345")));
        fixtures.put("enums", map("color", Color.GREEN, "colors", List.of(Color.RED, Color.GREEN)));
        fixtures.put("dates", map("date", new Date(MILLIS), "timestamp", new Timestamp(MILLIS)));
        fixtures.put("javaSqlDates", map("sqlDate", new java.sql.Date(MILLIS), "sqlTime", new java.sql.Time(MILLIS)));
        fixtures.put("localDateTime", map("value", LocalDateTime.of(2026, 11, 23, 15, 30, 45, 123456789)));
        fixtures.put("localDate", map("value", LocalDate.of(2026, 11, 23)));
        fixtures.put("localTime", map("value", LocalTime.of(15, 30, 45, 123456789)));
        fixtures.put("offsetDateTime", map("value",
                OffsetDateTime.of(2026, 11, 23, 15, 30, 45, 0, ZoneOffset.ofHours(8))));
        fixtures.put("zonedDateTime", map("value",
                ZonedDateTime.of(2026, 11, 23, 15, 30, 45, 0, ZoneId.of("Asia/Shanghai"))));
        fixtures.put("mapNull", map("a", null, "b", 1));
        fixtures.put("emptyCollections", map("arr", List.of(), "obj", Map.of()));
        fixtures.put("nested", map("data", map("a", 1, "list", list(1, null, map("x", null)))));
        fixtures.put("fieldOrder", map("z", 1, "a", 2, "m", 3));
        fixtures.put("arrayNull", list(1, null, "x"));
        fixtures.put("escapes", map("text", "中文\"引号\"\n换行\t制表"));
        fixtures.put("numbers", map("maxInt", Integer.MAX_VALUE, "minInt", Integer.MIN_VALUE,
                "third", 0.1 + 0.2, "neg", -0.5));
        fixtures.put("pojo", new Pojo());
        fixtures.put("pojoList", List.of(new Pojo(), new Pojo()));
        return fixtures;
    }

    private static LinkedHashMap<String, Object> map(Object... kv) {
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    private static List<Object> list(Object... items) {
        List<Object> list = new ArrayList<>();
        for (Object item : items) {
            list.add(item);
        }
        return list;
    }
}