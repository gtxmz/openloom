package com.openloom.core.converter;

import com.easy.query.core.basic.extension.conversion.ValueAutoConverter;
import com.easy.query.core.metadata.ColumnMetadata;
import com.easy.query.core.util.EasyClassUtil;
import com.easy.query.core.util.EasyMapUtil;
import com.easy.query.core.util.EasyStringUtil;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.annotation.JsonConvertIgnore;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.sql.Clob;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@XSlf4j
public class EasyQueryJsonConverter implements ValueAutoConverter<Object, Object> {
    @Getter
    //使用单例模式，避免创建多个对象实例，耗费内存
    private static final EasyQueryJsonConverter instance = new EasyQueryJsonConverter();
    private static final Map<ColumnMetadata, Type> CACHE_MAP = new ConcurrentHashMap<>();

    private EasyQueryJsonConverter() {
        //私有化构造函数，避免创建多个对象实例，耗费内存
    }

    @Override
    public String serialize(Object o, @NonNull ColumnMetadata columnMetadata) {
        if (o == null) {
            return null;
        }
        return o instanceof String ? (String) o : JsonUtils.serialize(o);
    }

    /**
     * 数据库列值转对象属性：CLOB 族列（H2/Oracle/达梦/DB2 等方言）经 rs.getObject() 读出的
     * Clob 对象先归一化为字符串，再按属性类型反序列化 JSON
     *
     * @param s              数据库列原始值
     * @param columnMetadata 列元数据
     * @return 反序列化后的属性值；空值返回 null
     */
    @Override
    public Object deserialize(Object s, @NonNull ColumnMetadata columnMetadata) {
        if (s == null) {
            return null;
        }
        String str = s instanceof Clob clob ? clobToString(clob)
                : s instanceof String ? (String) s : String.valueOf(s);
        if (StringUtils.isEmpty(str)) {
            return null;
        }
        return getObject(columnMetadata, str);
    }

    @Override
    public boolean apply(@NonNull Class<?> entityClass, @NonNull Class<Object> propertyType, String property) {
        return !entityClass.isAnnotationPresent(JsonConvertIgnore.class) //通过注解忽略的
                && !propertyType.isAnnotationPresent(JsonConvertIgnore.class) //通过注解忽略的
                && !propertyType.isEnum() //枚举有专门的转换器
                && !propertyType.equals(byte[].class); //byte数组不走json转换
        //其他不需要转换确被误转的使用@JsonConvertIgnore注解
    }

    /**
     * 读取 Clob 文本内容（getObject() 返回 Clob 而非字符串的方言下由 deserialize 调用）
     *
     * @param clob 数据库 Clob 对象
     * @return Clob 中的文本内容
     * @throws BusinessException 读取失败时抛出
     */
    private static String clobToString(Clob clob) {
        try {
            return clob.getSubString(1, (int) clob.length());
        } catch (SQLException e) {
            throw new BusinessException(500, "大文本列读取失败: " + e.getMessage());
        }
    }

    private @Nullable Object getObject(ColumnMetadata columnMetadata, String str) {
        if (EasyStringUtil.isBlank(str)) {
            return null;
        }
        // 如果是带引号的 JSON 字符串，先解析成普通字符串
        if (str.startsWith("\"") && str.endsWith("\"")) {
            str = JsonUtils.jsonToString(str);
        }
        return JsonUtils.deserialize(str,getFiledType(columnMetadata));
    }

    private Type getFiledType(ColumnMetadata columnMetadata) {
        return EasyMapUtil.computeIfAbsent(CACHE_MAP, columnMetadata, this::getFiledType0);
    }

    private Type getFiledType0(ColumnMetadata columnMetadata) {
        Class<?> entityClass = columnMetadata.getEntityMetadata().getEntityClass();
        Field declaredField =
                EasyClassUtil.getFieldByName(entityClass, columnMetadata.getPropertyName());
        return declaredField.getGenericType();
    }
}
