package com.openloom.common.json;

import com.openloom.common.utils.LenientDateParser;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Date;

/**
 * 日期时间反序列化器工厂：内部 JSON 读入侧对齐 snack4 的宽松语义。
 *
 * <p>数字按 epoch 毫秒解释（与写出侧一致）；文本先按对应类型的 ISO 格式解析，
 * 失败再交给 {@link LenientDateParser} 识别常见格式（{@code yyyy-MM-dd HH:mm:ss}、
 * 紧凑数字、纯时间等）。</p>
 *
 */
public final class OpenloomDateDeserializers {

    private static final ZoneId SYSTEM_ZONE = ZoneId.systemDefault();

    private OpenloomDateDeserializers() {
    }

    /**
     * 构建日期时间反序列化器。
     *
     * @param kind 类型分类
     * @param <T>  值类型
     * @return 反序列化器
     */
    public static <T> ValueDeserializer<T> of(OpenloomDateSerializers.Kind kind) {
        return new Impl<>(kind);
    }

    private static final class Impl<T> extends ValueDeserializer<T> {
        private final OpenloomDateSerializers.Kind kind;

        private Impl(OpenloomDateSerializers.Kind kind) {
            this.kind = kind;
        }

        @Override
        public Class<?> handledType() {
            return kind.javaType();
        }

        @Override
        @SuppressWarnings("unchecked")
        public T deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
            if (p.hasToken(JsonToken.VALUE_NULL)) {
                return null;
            }
            if (p.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return (T) fromDate(new Date(p.getLongValue()));
            }
            String text = p.getValueAsString();
            if (text == null) {
                return (T) ctxt.handleUnexpectedToken(kind.javaType(), p);
            }
            text = text.trim();
            if (text.isEmpty()) {
                return null;
            }
            Object direct = parseIso(text);
            if (direct != null) {
                return (T) direct;
            }
            Date date = LenientDateParser.parseQuietly(text);
            if (date == null) {
                return (T) ctxt.handleWeirdStringValue(kind.javaType(), text, "无法解析为日期时间");
            }
            return (T) fromDate(date);
        }

        private Object parseIso(String text) {
            try {
                return switch (kind) {
                    case LOCAL_DATE_TIME -> LocalDateTime.parse(text);
                    case LOCAL_DATE -> LocalDate.parse(text);
                    case LOCAL_TIME -> LocalTime.parse(text);
                    case OFFSET_DATE_TIME -> OffsetDateTime.parse(text);
                    case ZONED_DATE_TIME -> ZonedDateTime.parse(text);
                    default -> null;
                };
            } catch (DateTimeParseException e) {
                return null;
            }
        }

        private Object fromDate(Date date) {
            return switch (kind) {
                case DATE -> date;
                case TIMESTAMP -> new Timestamp(date.getTime());
                case SQL_DATE -> new java.sql.Date(date.getTime());
                case SQL_TIME -> new Time(date.getTime());
                case LOCAL_DATE_TIME -> LocalDateTime.ofInstant(date.toInstant(), SYSTEM_ZONE);
                case LOCAL_DATE -> date.toInstant().atZone(SYSTEM_ZONE).toLocalDate();
                case LOCAL_TIME -> date.toInstant().atZone(SYSTEM_ZONE).toLocalTime();
                case OFFSET_DATE_TIME -> date.toInstant().atZone(SYSTEM_ZONE).toOffsetDateTime();
                case ZONED_DATE_TIME -> date.toInstant().atZone(SYSTEM_ZONE);
            };
        }
    }
}