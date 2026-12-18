package com.openloom.core.converter;

import com.easy.query.core.basic.extension.conversion.ValueAutoConverter;
import com.easy.query.core.metadata.ColumnMetadata;
import com.easy.query.core.util.EasyObjectUtil;
import com.openloom.common.domain.CodeEnum;
import com.openloom.common.utils.EnumTools;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;

/**
 * EasyQuery中的枚举转换器
 */
@XSlf4j
public class EasyQueryEnumNumberConverter implements ValueAutoConverter<CodeEnum<?>, Number> {
    @Getter
    //使用单例模式，避免创建多个对象实例，耗费内存
    private static final EasyQueryEnumNumberConverter instance = new EasyQueryEnumNumberConverter();

    private EasyQueryEnumNumberConverter() {
        //私有化构造函数，避免创建多个对象实例，耗费内存
    }

    /**
     * 枚举转Number
     */
    @Override
    public Number serialize(CodeEnum<?> iEnum, @NonNull ColumnMetadata columnMetadata) {
        if (iEnum == null) {
            return null;
        }
        return EnumTools.enumToCode(iEnum);
    }

    /**
     * Number转枚举
     */
    @Override
    public CodeEnum<?> deserialize(Number num, @NonNull ColumnMetadata columnMetadata) {
        if (num == null) {
            return null;
        }
        return EnumTools.codeToEnum(num, EasyObjectUtil.typeCast(columnMetadata.getPropertyType()));
    }

    /**
     * 判断是否支持字段类型
     */
    @Override
    public boolean apply(@NonNull Class<?> entityClass, @NonNull Class<CodeEnum<?>> propertyType, String property) {
        return CodeEnum.class.isAssignableFrom(propertyType) && propertyType.isEnum();
    }
}
