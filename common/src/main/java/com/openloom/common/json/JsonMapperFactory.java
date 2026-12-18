package com.openloom.common.json;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.Map;

/**
 * 内部 JSON 映射器工厂：构建 openloom 内部序列化/反序列化使用的 Jackson 映射器。
 *
 * <p>读入宽松（单引号/无引号键名/尾逗号）、浮点按 BigDecimal、忽略未知字段、字段任意可见性；
 * 写出省略 Bean 属性与 Map 值的 null、数组元素保留 null、字段按声明顺序。</p>
 *
 */
public final class JsonMapperFactory {

    private static final JsonMapper MAPPER = builder(false).build();
    private static final JsonMapper PRETTY_MAPPER = builder(true).build();
    private static final JsonMapper API_MAPPER = builder(false).addModule(apiModule()).build();

    private JsonMapperFactory() {
    }

    /**
     * 内部默认映射器。
     *
     * @return 映射器
     */
    public static JsonMapper mapper() {
        return MAPPER;
    }

    /**
     * 缩进格式化映射器。
     *
     * @return 映射器
     */
    public static JsonMapper prettyMapper() {
        return PRETTY_MAPPER;
    }

    /**
     * 对外协议映射器：Long 输出字符串，其余同内部默认。
     *
     * @return 映射器
     */
    public static JsonMapper apiMapper() {
        return API_MAPPER;
    }

    /**
     * 构建基础映射器构造器，供对外 HTTP 层按需继续定制。
     *
     * @param pretty 是否缩进格式化
     * @return 构造器
     */
    public static JsonMapper.Builder builder(boolean pretty) {
        JsonFactory factory = JsonFactory.builder()
                .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES,
                        JsonReadFeature.ALLOW_UNQUOTED_PROPERTY_NAMES,
                        JsonReadFeature.ALLOW_TRAILING_COMMA)
                .build();

        JsonMapper.Builder builder = JsonMapper.builder(factory)
                .configure(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, true)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
                .configure(MapperFeature.PROPAGATE_TRANSIENT_MARKER, true)
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, false)
                .configure(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS, true)
                .changeDefaultVisibility(vc -> vc.withVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY))
                .changeDefaultPropertyInclusion(_ -> JsonInclude.Value.construct(
                        JsonInclude.Include.NON_NULL, JsonInclude.Include.USE_DEFAULTS))
                .withConfigOverride(Map.class, override -> override.setInclude(JsonInclude.Value.construct(
                        JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL)))
                .annotationIntrospector(new OpenloomAnnotationIntrospector())
                .addModule(new OpenloomJacksonModule())
                .addModule(dateModule());

        if (pretty) {
            builder.enable(SerializationFeature.INDENT_OUTPUT);
        }
        return builder;
    }

    /**
     * 日期时间读入模块：数字按毫秒、文本宽松识别（与写出副作用对称）。
     *
     * @return 模块
     */
    public static SimpleModule dateModule() {
        SimpleModule module = new SimpleModule("openloom-json-date-read");
        module.addDeserializer(Date.class, OpenloomDateDeserializers.of(OpenloomDateSerializers.Kind.DATE));
        module.addDeserializer(Timestamp.class, OpenloomDateDeserializers.of(OpenloomDateSerializers.Kind.TIMESTAMP));
        module.addDeserializer(java.sql.Date.class, OpenloomDateDeserializers.of(OpenloomDateSerializers.Kind.SQL_DATE));
        module.addDeserializer(Time.class, OpenloomDateDeserializers.of(OpenloomDateSerializers.Kind.SQL_TIME));
        module.addDeserializer(LocalDateTime.class,
                OpenloomDateDeserializers.of(OpenloomDateSerializers.Kind.LOCAL_DATE_TIME));
        module.addDeserializer(LocalDate.class, OpenloomDateDeserializers.of(OpenloomDateSerializers.Kind.LOCAL_DATE));
        module.addDeserializer(LocalTime.class, OpenloomDateDeserializers.of(OpenloomDateSerializers.Kind.LOCAL_TIME));
        module.addDeserializer(OffsetDateTime.class,
                OpenloomDateDeserializers.of(OpenloomDateSerializers.Kind.OFFSET_DATE_TIME));
        module.addDeserializer(ZonedDateTime.class,
                OpenloomDateDeserializers.of(OpenloomDateSerializers.Kind.ZONED_DATE_TIME));
        return module;
    }

    /**
     * 对外协议模块：Long/long 输出字符串。
     *
     * @return 模块
     */
    public static SimpleModule apiModule() {
        ValueSerializer<Long> longAsString = new ValueSerializer<>() {
            @Override
            public void serialize(Long value, JsonGenerator gen, SerializationContext ctx) throws JacksonException {
                if (value == null) {
                    gen.writeNull();
                } else {
                    gen.writeString(String.valueOf(value));
                }
            }

            @Override
            public void serializeWithType(Long value, JsonGenerator gen, SerializationContext ctx,
                                           tools.jackson.databind.jsontype.TypeSerializer typeSer) throws JacksonException {
                serialize(value, gen, ctx);
            }

            @Override
            public ValueSerializer<?> createContextual(SerializationContext ctx, BeanProperty property) {
                return super.createContextual(ctx, property);
            }
        };

        SimpleModule module = new SimpleModule("openloom-json-api");
        module.addSerializer(Long.class, longAsString);
        module.addSerializer(long.class, longAsString);
        return module;
    }
}