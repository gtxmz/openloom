package com.openloom.core.converter;

import com.easy.query.core.basic.extension.conversion.ValueAutoConverter;
import com.easy.query.core.metadata.ColumnMetadata;
import com.easy.query.core.util.EasyObjectUtil;
import com.openloom.common.domain.CodeEnum;
import com.openloom.common.utils.EnumTools;
import com.openloom.common.utils.StringUtils;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;

/**
 * EasyQuery中的枚举转换器
 */
@XSlf4j
public class EasyQueryEnumStringConverter implements ValueAutoConverter<Enum<?>, String> {
    @Getter
    //使用单例模式，避免创建多个对象实例，耗费内存
    private static final EasyQueryEnumStringConverter instance = new EasyQueryEnumStringConverter();

    private EasyQueryEnumStringConverter() {
        //私有化构造函数，避免创建多个对象实例，耗费内存
    }

    /**
     * 枚举转String
     */
    @Override
    public String serialize(Enum<?> iEnum, @NonNull ColumnMetadata columnMetadata) {
        if (iEnum == null) {
            return null;
        }
        return iEnum.toString();
    }

    /**
     * String转枚举
     */
    @Override
    public Enum<?> deserialize(String str, @NonNull ColumnMetadata columnMetadata) {
        if (StringUtils.isEmpty(str)) {
            return null;
        }
        return EnumTools.valueOfIgnoreCase(EasyObjectUtil.typeCast(columnMetadata.getPropertyType()), str);
    }

    /**
     * 判断是否支持字段类型
     */
    @Override
    public boolean apply(@NonNull Class<?> entityClass, @NonNull Class<Enum<?>> propertyType, String property) {
        return !CodeEnum.class.isAssignableFrom(propertyType) && propertyType.isEnum();
    }
}
