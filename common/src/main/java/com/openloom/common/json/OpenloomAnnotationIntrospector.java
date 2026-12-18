package com.openloom.common.json;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.openloom.common.annotation.JsonField;
import tools.jackson.databind.PropertyName;
import tools.jackson.databind.cfg.MapperConfig;
import tools.jackson.databind.introspect.Annotated;
import tools.jackson.databind.introspect.AnnotatedClass;
import tools.jackson.databind.introspect.AnnotatedMember;
import tools.jackson.databind.introspect.JacksonAnnotationIntrospector;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 把中性的 {@link JsonField} 语义翻译为底层 JSON 库元数据。
 *
 * <p>等价映射：name → 属性名；encode=false → 只读不写；ignore=true → 完全忽略；
 * format → 日期时间格式。未标注时完全沿用底层注解语义。</p>
 *
 */
public class OpenloomAnnotationIntrospector extends JacksonAnnotationIntrospector {

    @Override
    public PropertyName findNameForSerialization(MapperConfig<?> config, Annotated a) {
        JsonField field = a.getAnnotation(JsonField.class);
        if (field != null && !field.name().isEmpty()) {
            return PropertyName.construct(field.name());
        }
        return super.findNameForSerialization(config, a);
    }

    /**
     * 含注解改名的类按声明顺序输出：Jackson 会把改名属性挪到末尾，显式顺序可把它还原。
     *
     * <p>顺序口径与 snack4 一致：子类字段在前、父类字段在后（实测 4.0.59）。</p>
     */
    @Override
    public String[] findSerializationPropertyOrder(MapperConfig<?> config, AnnotatedClass ac) {
        Class<?> raw = ac.getRawType();
        if (raw == null) {
            return null;
        }
        Set<String> names = new LinkedHashSet<>();
        boolean renamed = false;
        for (Class<?> type = raw; type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                int modifiers = field.getModifiers();
                if (Modifier.isStatic(modifiers) || field.isSynthetic()) {
                    continue;
                }
                JsonField annotation = field.getAnnotation(JsonField.class);
                if (annotation != null && !annotation.name().isEmpty()) {
                    renamed = true;
                    names.add(annotation.name());
                } else {
                    names.add(field.getName());
                }
            }
        }
        return renamed ? names.toArray(new String[0]) : null;
    }

    @Override
    public PropertyName findNameForDeserialization(MapperConfig<?> config, Annotated a) {
        JsonField field = a.getAnnotation(JsonField.class);
        if (field != null && !field.name().isEmpty()) {
            return PropertyName.construct(field.name());
        }
        return super.findNameForDeserialization(config, a);
    }

    @Override
    public boolean hasIgnoreMarker(MapperConfig<?> config, AnnotatedMember member) {
        JsonField field = member.getAnnotation(JsonField.class);
        if (field != null && field.ignore()) {
            return true;
        }
        return super.hasIgnoreMarker(config, member);
    }

    @Override
    public JsonProperty.Access findPropertyAccess(MapperConfig<?> config, Annotated a) {
        JsonField field = a.getAnnotation(JsonField.class);
        if (field != null && !field.encode()) {
            return JsonProperty.Access.WRITE_ONLY;
        }
        return super.findPropertyAccess(config, a);
    }

    @Override
    public JsonFormat.Value findFormat(MapperConfig<?> config, Annotated a) {
        JsonField field = a.getAnnotation(JsonField.class);
        if (field != null && !field.format().isEmpty()) {
            return JsonFormat.Value.forPattern(field.format());
        }
        return super.findFormat(config, a);
    }
}