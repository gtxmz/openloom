package com.openloom.core.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.openloom.common.json.OpenloomAnnotationIntrospector;
import com.openloom.common.json.OpenloomDateSerializers;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.serialization.jackson3.Jackson3StringSerializer;
import org.noear.solon.serialization.prop.JsonProps;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.Map;

/**
 * 对外 HTTP JSON 定制：在官方 Jackson3 插件默认行为之上补齐 snack4 对齐项。
 *
 * <p>补齐内容：关闭属性字母序、Map 值 null 省略、{@code @type} 默认多态关闭、中性注解
 * {@code @JsonField} 生效、日期格式可被字段级 format 覆盖。</p>
 *
 */
@XSlf4j
@Component
public class OpenLoomJsonConfig {

    @Inject
    private Jackson3StringSerializer serializer;

    /**
     * 启动期定制序列化/反序列化映射器并做自检。
     */
    @Init
    public void init() {
        JsonProps props = JsonProps.create(Solon.context());

        registerDateEncoders(props);

        JsonMapper serializeMapper = serializer.getSerializeConfig().getMapper().rebuild()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, false)
                .withConfigOverride(Map.class, override -> override.setInclude(JsonInclude.Value.construct(
                        JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL)))
                .annotationIntrospector(new OpenloomAnnotationIntrospector())
                .build();
        serializer.getSerializeConfig().setMapper(serializeMapper);

        JsonMapper deserializeMapper = serializer.getDeserializeConfig().getMapper().rebuild()
                .deactivateDefaultTyping()
                .annotationIntrospector(new OpenloomAnnotationIntrospector())
                .build();
        serializer.getDeserializeConfig().setMapper(deserializeMapper);

        serializer.refresh();

        log.info("OpenloomJsonConfig: serializer={}, jackson-databind version={}",
                serializer.name(), jacksonVersion());
    }

    /**
     * 日期编码器：与 app.yml 的 dateAsFormat 同源，字段级 {@code @JsonField(format)} 优先。
     */
    private void registerDateEncoders(JsonProps props) {
        String pattern = props == null ? null : props.dateAsFormat;
        String timeZone = props == null ? null : props.dateAsTimeZone;

        if (pattern != null && !pattern.isEmpty()) {
            serializer.addEncoder(Date.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.DATE, pattern, timeZone));
            serializer.addEncoder(Timestamp.class,
                    OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.TIMESTAMP, pattern, timeZone));
            serializer.addEncoder(LocalDateTime.class,
                    OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.LOCAL_DATE_TIME, pattern, timeZone));
            serializer.addEncoder(LocalDate.class,
                    OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.LOCAL_DATE, pattern, timeZone));
            serializer.addEncoder(OffsetDateTime.class,
                    OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.OFFSET_DATE_TIME, pattern, timeZone));
            serializer.addEncoder(ZonedDateTime.class,
                    OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.ZONED_DATE_TIME, pattern, timeZone));
        }
        // snack4 的 dateAsFormat 不覆盖 LocalTime，保持 toString 形态
        serializer.addEncoder(LocalTime.class, OpenloomDateSerializers.of(OpenloomDateSerializers.Kind.LOCAL_TIME, null, null));
    }

    private String jacksonVersion() {
        String version = JsonMapper.class.getPackage().getImplementationVersion();
        return version == null ? "unknown" : version;
    }
}