package com.openloom.common.json;

import tools.jackson.databind.module.SimpleModule;

import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Date;

/**
 * 内部 JSON 序列化模块：统一 openloom 内部日期时间输出形态。
 *
 * <p>内部语义与对外 HTTP 不同，不读取 app.yml 的 dateAsFormat，见 {@link OpenloomDateSerializers}。</p>
 *
 */
public class OpenloomJacksonModule extends SimpleModule {

    /**
     * 构建模块。
     */
    public OpenloomJacksonModule() {
        super("openloom-json");

        addSerializer(Date.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.DATE, null, null));
        addSerializer(Timestamp.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.TIMESTAMP, null, null));
        addSerializer(java.sql.Date.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.SQL_DATE, null, null));
        addSerializer(Time.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.SQL_TIME, null, null));
        addSerializer(LocalDateTime.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.LOCAL_DATE_TIME, null, null));
        addSerializer(LocalDate.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.LOCAL_DATE, null, null));
        addSerializer(LocalTime.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.LOCAL_TIME, null, null));
        addSerializer(OffsetDateTime.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.OFFSET_DATE_TIME, null, null));
        addSerializer(ZonedDateTime.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.ZONED_DATE_TIME, null, null));
    }
}