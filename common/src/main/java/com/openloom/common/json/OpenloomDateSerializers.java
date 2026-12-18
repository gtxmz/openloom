package com.openloom.common.json;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.openloom.common.annotation.JsonField;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

import java.sql.Time;
import java.sql.Timestamp;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Date;
import java.util.TimeZone;

/**
 * 日期时间序列化器工厂。
 *
 * <p>未指定格式时：{@link Date} 系列输出 epoch 毫秒，{@link LocalDate}/{@link LocalTime}/
 * {@link OffsetDateTime}/{@link ZonedDateTime} 输出 ISO 文本，{@link LocalDateTime} 按系统时区输出 epoch 毫秒。</p>
 *
 * <p>指定格式时按格式输出；属性上的 {@link JsonField#format()}（经 {@link JsonFormat} 传导）优先于工厂格式。</p>
 *
 */
public final class OpenloomDateSerializers {

    private OpenloomDateSerializers() {
    }

    /**
     * 日期时间类型分类。
     */
    public enum Kind {
        /**
         * java.util.Date
         */
        DATE(Date.class),
        /**
         * java.sql.Timestamp
         */
        TIMESTAMP(Timestamp.class),
        /**
         * java.sql.Date
         */
        SQL_DATE(java.sql.Date.class),
        /**
         * java.sql.Time
         */
        SQL_TIME(Time.class),
        /**
         * java.time.LocalDateTime
         */
        LOCAL_DATE_TIME(LocalDateTime.class),
        /**
         * java.time.LocalDate
         */
        LOCAL_DATE(LocalDate.class),
        /**
         * java.time.LocalTime
         */
        LOCAL_TIME(LocalTime.class),
        /**
         * java.time.OffsetDateTime
         */
        OFFSET_DATE_TIME(OffsetDateTime.class),
        /**
         * java.time.ZonedDateTime
         */
        ZONED_DATE_TIME(ZonedDateTime.class);

        private final Class<?> javaType;

        Kind(Class<?> javaType) {
            this.javaType = javaType;
        }

        /**
         * 对应的 Java 类型。
         *
         * @return Java 类型
         */
        public Class<?> javaType() {
            return javaType;
        }
    }

    /**
     * 构建日期时间序列化器。
     *
     * @param kind     类型分类
     * @param pattern  输出格式（为空表示默认形态）
     * @param timeZone 时区 id（为空表示系统时区）
     * @param <T>      值类型
     * @return 序列化器
     */
    @SuppressWarnings("unchecked")
    public static <T> ValueSerializer<T> of(Kind kind, String pattern, String timeZone) {
        return (ValueSerializer<T>) new Impl(kind, pattern, timeZone);
    }

    private static final class Impl extends ValueSerializer<Object> {
        private final Kind kind;
        private final String pattern;
        private final String timeZone;

        private Impl(Kind kind, String pattern, String timeZone) {
            this.kind = kind;
            this.pattern = pattern;
            this.timeZone = timeZone;
        }

        @Override
        public Class<?> handledType() {
            return kind.javaType();
        }

        @Override
        public ValueSerializer<?> createContextual(SerializationContext ctxt, BeanProperty property) {
            if (property == null) {
                return this;
            }
            JsonFormat.Value format = property.findPropertyFormat(ctxt.getConfig(), kind.javaType());
            if (format != null && format.hasPattern()) {
                String zone = format.hasTimeZone() ? format.getTimeZone().getID() : timeZone;
                return new Impl(kind, format.getPattern(), zone);
            }
            return this;
        }

        @Override
        public void serialize(Object value, JsonGenerator gen, SerializationContext ctxt) throws JacksonException {
            if (value == null) {
                gen.writeNull();
                return;
            }
            if (pattern == null || pattern.isEmpty()) {
                writeDefault(value, gen);
            } else {
                gen.writeString(format(value));
            }
        }

        private void writeDefault(Object value, JsonGenerator gen) {
            switch (kind) {
                case DATE, TIMESTAMP, SQL_DATE, SQL_TIME -> gen.writeNumber(((Date) value).getTime());
                case LOCAL_DATE_TIME ->
                        gen.writeNumber(((LocalDateTime) value).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
                default -> gen.writeString(value.toString());
            }
        }

        private String format(Object value) {
            switch (kind) {
                case DATE, TIMESTAMP, SQL_DATE, SQL_TIME -> {
                    DateFormat dateFormat = new SimpleDateFormat(pattern);
                    if (timeZone != null && !timeZone.isEmpty()) {
                        dateFormat.setTimeZone(TimeZone.getTimeZone(timeZone));
                    }
                    return dateFormat.format((Date) value);
                }
                case LOCAL_DATE -> {
                    return formatTemporal(((LocalDate) value).atStartOfDay());
                }
                default -> {
                    return formatTemporal((TemporalAccessor) value);
                }
            }
        }

        private String formatTemporal(TemporalAccessor value) {
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern);
            if (timeZone != null && !timeZone.isEmpty()) {
                formatter = formatter.withZone(ZoneId.of(timeZone));
            }
            return formatter.format(value);
        }
    }
}