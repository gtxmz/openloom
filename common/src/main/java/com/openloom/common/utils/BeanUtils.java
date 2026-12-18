package com.openloom.common.utils;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.ReflectUtil;
import com.openloom.common.annotation.BeanCopyIgnore;
import com.openloom.common.lambda.Property;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.Solon;
import org.noear.solon.core.handle.Context;

import java.lang.annotation.Annotation;
import java.lang.invoke.SerializedLambda;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 通过反射获取字段、复制字段的值
 */
@XSlf4j
public class BeanUtils {
    private static final Map<Class<?>, List<Field>> allFieldsInClass = new ConcurrentHashMap<>();

    /**
     * 精确名称复制元数据缓存：源类字段名 → 字段与忽略标记（构建一次，复制时哈希查找）
     */
    private static final Map<Class<?>, CopyMeta> copyMetas = new ConcurrentHashMap<>();

    @NonNull
    public static List<Field> getAllFields(Class<?> clazz) {
        if (clazz == null) {
            return new ArrayList<>();
        }
        // 从缓存中获取
        if (allFieldsInClass.containsKey(clazz)) {
            return allFieldsInClass.get(clazz);
        }
        return allFieldsInClass.computeIfAbsent(clazz, k -> {
            //获取该类的所有字段
            var fields = new ArrayList<>(Arrays.asList(clazz.getDeclaredFields()));
            //获取该类的父类
            var superclass = clazz.getSuperclass();
            while (superclass != null && superclass != Object.class) {//如果父类不是Object.class则一直循环往上获取（接口/Object的父类为null，需判空）
                //将父类的字段添加到字段列表中
                fields.addAll(Arrays.asList(superclass.getDeclaredFields()));
                //再获取父类的父类
                superclass = superclass.getSuperclass();
            }
            return fields;
        });
    }

    /**
     * 获取源类的精确名称复制元数据：字段按声明顺序缓存，同名字段保留首个（与线性查找 findFirst 口径一致），
     * 并预置可访问与 @BeanCopyIgnore 标记
     *
     * @param clazz 源类
     * @return 复制元数据
     */
    private static CopyMeta copyMeta(Class<?> clazz) {
        return copyMetas.computeIfAbsent(clazz, k -> {
            var fields = new HashMap<String, CopyField>(16);
            for (var field : getAllFields(k)) {
                try {
                    field.setAccessible(true);
                } catch (RuntimeException e) {
                    //JDK 内部类字段不可开放：保持原线性路径的「访问失败仅告警」口径，读取时再兜底
                }
                fields.putIfAbsent(field.getName(),
                        new CopyField(field, field.isAnnotationPresent(BeanCopyIgnore.class)));
            }
            return new CopyMeta(Map.copyOf(fields));
        });
    }

    @Nullable
    public static Object getFieldValue(Object obj, String fieldName) {
        return BeanUtil.getFieldValue(obj, fieldName);
    }

    /**
     * 设置字段值，通过反射设置字段值，并不调用setXXX方法<br>
     * 对象同样支持Map类型，fieldNameOrIndex即为key，支持：
     * <ul>
     *     <li>Map</li>
     *     <li>List</li>
     *     <li>Bean</li>
     * </ul>
     *
     * @param bean             Bean
     * @param fieldNameOrIndex 字段名或序号，序号支持负数
     * @param value            值
     * @return bean，当为数组时，返回一个新的数组
     */
    @NonNull
    public static Object setFiledValue(@NonNull Object bean, String fieldNameOrIndex, Object value) {
        return BeanUtil.setFieldValue(bean, fieldNameOrIndex, value);
    }

    /**
     * 获取含指定注解的所有字段（包括继承自父类的）
     *
     * @param clazz     类型
     * @param annoClass 注解类型
     * @return 字段列表
     */
    @NonNull
    public static List<Field> getAllFields(Class<?> clazz, Class<? extends Annotation> annoClass) {
        if (clazz == null || annoClass == null) {
            return new ArrayList<>();
        }
        var allFields = getAllFields(clazz);
        allFields = allFields.stream().filter(f -> f.isAnnotationPresent(annoClass)).toList();
        allFields.forEach(f -> f.setAccessible(true));
        return allFields;
    }

    /**
     * 获取对象所有字段（包括继承自父类的）
     *
     * @param obj 对象
     * @return 字段列表
     */
    @NonNull
    public static List<Field> getAllFields(Object obj) {
        if (obj == null) {
            return new ArrayList<>();
        }
        return getAllFields(obj.getClass());
    }

    /**
     * 获取对象所有含指定注解的字段（包括继承自父类的）
     *
     * @param obj       对象
     * @param annoClass 注解类型
     * @return 字段列表
     */
    @NonNull
    public static List<Field> getAllFields(@Nullable Object obj, @Nullable Class<? extends Annotation> annoClass) {
        if (obj == null || annoClass == null) {
            return new ArrayList<>();
        }
        return getAllFields(obj.getClass(), annoClass);
    }

    /**
     * 从源对象复制同名属性到目标对象（名称相同类型不同的符合条件的情况会进行转换）
     * <p>
     * 设计说明：逐字段尽力复制，某个字段类型不兼容或转换失败时仅告警并跳过该字段，
     * 不抛异常，不影响其他字段的复制。
     *
     * @param source           源对象
     * @param target           目标对象
     * @param ignoreCase       是否忽略大小写
     * @param ignoreProperties 要忽略的字段名称（可以多个）
     */
    public static void copyProperties(@Nullable Object source, @Nullable Object target, boolean ignoreCase, String... ignoreProperties) {
        if (source == null || target == null) {
            return;
        }
        //忽略大小写路径保留原线性扫描口径（跨大小写重名/首个匹配语义完全一致）
        if (ignoreCase) {
            copyPropertiesIgnoreCase(source, target, ignoreProperties);
            return;
        }
        //精确名称路径：源字段经构建期缓存哈希查找，忽略字段预转集合
        var sourceMeta = copyMeta(source.getClass());
        var targetFields = getAllFields(target);
        var ignoredNames = new HashSet<String>();
        if (ignoreProperties != null) {
            for (var ignoreProperty : ignoreProperties) {
                if (!StringUtils.isEmpty(ignoreProperty)) {
                    ignoredNames.add(ignoreProperty);
                }
            }
        }
        //遍历目标类所有字段
        for (var targetField : targetFields) {
            //字段有可能是private的，设置成可访问的
            targetField.setAccessible(true);
            try {
                //获取字段名称
                var fieldName = targetField.getName();
                //判断是否要忽略该字段，若要忽略，直接返回
                if (ignoredNames.contains(fieldName)) {
                    continue;
                }
                //查找源类中的同名字段
                var sourceField = sourceMeta.sourceFields().get(fieldName);
                //在源类的字段中有同样的
                if (sourceField != null && !sourceField.ignored()) {
                    copyField(source, target, sourceField.field(), targetField);
                }
            } catch (Throwable e) {
                //有意设计：单字段复制失败仅告警并跳过，继续处理其他字段
                log.warn("复制字段[{}]失败: {}", targetField.getName(), e.getMessage());
            }
        }
    }

    /**
     * 忽略大小写的复制路径：保留原线性扫描实现（源字段逐次 equalsIgnoreCase 查找首个匹配）
     *
     * @param source           源对象
     * @param target           目标对象
     * @param ignoreProperties 要忽略的字段名称（可以多个）
     */
    private static void copyPropertiesIgnoreCase(Object source, Object target, String... ignoreProperties) {
        //获取源类所有字段
        var sourceFields = getAllFields(source);
        //获取目标类所有字段
        var targetFields = getAllFields(target);
        //遍历目标类所有字段
        targetFields.forEach(targetField -> {
            //字段有可能是private的，设置成可访问的
            targetField.setAccessible(true);
            try {
                //获取字段名称
                var fieldName = targetField.getName();
                //判断是否要忽略该字段，若要忽略，直接返回
                if (Arrays.stream(ignoreProperties).anyMatch(i -> {
                    if (StringUtils.isEmpty(i)) {
                        return false;
                    }
                    return i.equalsIgnoreCase(fieldName);
                })) {
                    return;
                }
                //查找源类中的同名字段
                var sourceField = sourceFields.stream().filter(x -> x.getName().equalsIgnoreCase(fieldName))
                        .findFirst().orElse(null);
                //在源类的字段中有同样的
                if (sourceField != null) {
                    //字段有可能是private的，设置成可访问的
                    sourceField.setAccessible(true);
                    //源字段有@BeanCopyIgnore注解则不赋值
                    if (sourceField.isAnnotationPresent(BeanCopyIgnore.class)) {
                        return;
                    }
                    copyField(source, target, sourceField, targetField);
                }
            } catch (Throwable e) {
                //有意设计：单字段复制失败仅告警并跳过，继续处理其他字段
                log.warn("复制字段[{}]失败: {}", targetField.getName(), e.getMessage());
            }
        });
    }

    /**
     * 从源字段取值并按目标字段类型赋值（类型一致克隆、可转换类型按原口径转换、null 跳过）
     *
     * @param source      源对象
     * @param target      目标对象
     * @param sourceField 源字段
     * @param targetField 目标字段
     * @throws IllegalAccessException 字段访问失败（由调用方告警跳过）
     */
    private static void copyField(Object source, Object target, Field sourceField, Field targetField)
            throws IllegalAccessException {
        //获取源类中该字段的值
        var fieldVal = sourceField.get(source);
        if (fieldVal == null) {
            return;
        }
        //类型一致，直接克隆后赋值，避免非基本类型字段赋值了源类中该字段的引用导致源类中的数据变化影响到目标类
        //当然也可能克隆失败，则直接赋值原值
        if (sourceField.getType().equals(targetField.getType())) {
            targetField.set(target, ObjectUtil.cloneIfPossible(fieldVal));
        }
        //各种类型转字符串
        else if (typeMatches(targetField, String.class)) {
            targetField.set(target, String.valueOf(fieldVal));
        }
        //字符串转枚举
        else if (targetField.getType().isEnum()) {
            var val = Convert.toEnum(Convert.typeCast(targetField.getType()), fieldVal);
            if (val != null) {
                targetField.set(target, val);
            }
        }
        //各种类型转Double（可能有精度问题）
        else if (typeMatches(targetField, Double.class)) {
            var val = Convert.toDouble(fieldVal);
            if (val != null) {
                targetField.set(target, val);
            }
        }
        //各种类型转BigDecimal
        else if (typeMatches(targetField, BigDecimal.class)) {
            var val = Convert.toBigDecimal(fieldVal);
            if (val != null) {
                targetField.set(target, val);
            }
        }
        //各种类型转Float（可能有精度问题）
        else if (typeMatches(targetField, Float.class)) {
            var val = Convert.toFloat(fieldVal);
            if (val != null) {
                targetField.set(target, val);
            }
        }
        //各种类型转Boolean，转String后支持的值为：true、false、yes、ok、no，1,0
        else if (typeMatches(targetField, Boolean.class)) {
            var val = Convert.toBool(fieldVal);
            if (val != null) {
                targetField.set(target, val);
            }
        }
        //各种类型转BigInteger
        else if (typeMatches(targetField, BigInteger.class)) {
            var val = Convert.toBigInteger(fieldVal);
            if (val != null) {
                targetField.set(target, val);
            }
        }
    }

    /**
     * 判断目标字段类型与指定包装类型是否匹配（泛型类型相同，或基本类型与对应包装类互匹配）
     *
     * @param field        目标字段
     * @param wrapperClass 包装类型
     * @return 是否匹配
     */
    private static boolean typeMatches(Field field, Class<?> wrapperClass) {
        if (field.getGenericType() == wrapperClass) {
            return true;
        }
        var type = field.getType();
        if (!type.isPrimitive()) {
            return false;
        }
        return wrapperClass == Boolean.class && type == boolean.class
                || wrapperClass == Byte.class && type == byte.class
                || wrapperClass == Character.class && type == char.class
                || wrapperClass == Short.class && type == short.class
                || wrapperClass == Integer.class && type == int.class
                || wrapperClass == Long.class && type == long.class
                || wrapperClass == Float.class && type == float.class
                || wrapperClass == Double.class && type == double.class;
    }

    /**
     * 从源对象复制同名属性到目标对象（名称相同类型不同的符合条件的情况会进行转换）
     * <p>
     * 设计说明：逐字段尽力复制，某个字段类型不兼容或转换失败时仅告警并跳过该字段，
     * 不抛异常，不影响其他字段的复制。
     *
     * @param source           源对象
     * @param target           目标对象
     * @param ignoreProperties 要忽略的字段名称（可以多个）
     */
    public static void copyProperties(Object source, Object target, String... ignoreProperties) {
        copyProperties(source, target, false, ignoreProperties);
    }

    /**
     * 创建目标类型的对象并从源对象复制同名属性到目标对象（名称相同类型不同的符合条件的情况会进行转换）
     *
     * @param source           源对象
     * @param targetClass      目标类型
     * @param ignoreProperties 要忽略的字段名称（可以多个）
     * @return 由目标类型创建的对象
     */
    public static <T> T copyProperties(Object source, Class<T> targetClass, String... ignoreProperties) {
        return copyProperties(source, targetClass, false, ignoreProperties);
    }

    /**
     * 创建目标类型的对象并从源对象复制同名属性到目标对象（名称相同类型不同的符合条件的情况会进行转换）
     *
     * @param source           源对象
     * @param targetClass      目标类型
     * @param ignoreCase       是否忽略大小写
     * @param ignoreProperties 要忽略的字段名称（可以多个）
     * @return 由目标类型创建的对象
     */
    public static <T> T copyProperties(Object source, Class<T> targetClass, boolean ignoreCase, String... ignoreProperties) {
        T target = ReflectUtil.newInstanceIfPossible(targetClass);
        copyProperties(source, target, ignoreCase, ignoreProperties);
        return target;
    }

    /**
     * 合并对象属性到Map中，若有重名对象，后面的会覆盖前面的
     *
     * @param objs 要合并的对象（多个）
     * @return 合并后的map对象
     */
    public static Map<String, Object> MergeObjects(Object... objs) {
        var map = new HashMap<String, Object>();
        if (objs != null) {
            for (Object obj : objs) {
                if (obj != null) {
                    var fields = getAllFields(obj);
                    for (var field : fields) {
                        var name = field.getName();
                        var value = BeanUtil.getFieldValue(obj, name);
                        map.put(name, value);
                    }
                }
            }
        }
        return map;
    }

    /**
     * 从action方法或者Controller上获取注解
     *
     * @param ctx http请求上下文
     * @param clz 注解类型
     * @return 注解对象
     */
    public static <T extends Annotation> T getAnnoFromContext(Context ctx, Class<T> clz) {
        if (ctx == null || ctx.action() == null) {
            return null;
        }
        T anno = ctx.action().method().getAnnotation(clz);
        if (anno == null) {
            anno = ctx.action().controller().annotationGet(clz);
        }
        return anno;
    }

    public static <T> String getPropName(Property<T, ?> property) {
        if (property == null) {
            return null;
        } else {
            try {
                Method declaredMethod = property.getClass().getDeclaredMethod("writeReplace");
                declaredMethod.setAccessible(Boolean.TRUE);
                SerializedLambda serializedLambda = (SerializedLambda) declaredMethod.invoke(property);
                String method = serializedLambda.getImplMethodName();
                String attr;
                if (method.startsWith("get")) {
                    attr = method.substring(3);
                } else {
                    attr = method.substring(2);
                }
                return Character.isLowerCase(attr.charAt(0)) ? attr : Character.toLowerCase(attr.charAt(0)) + attr.substring(1);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * 获取bean对象
     * 通过使用工具类包一层，避免将来的兼容性问题
     *
     * @param clz bean对象类型
     * @param <T> bean对象类型
     * @return bean对象
     */
    public static <T> T getBean(Class<T> clz) {
        return Solon.context().getBean(clz);
    }

    /**
     * 获取bean对象
     * 通过使用工具类包一层，避免将来的兼容性问题
     *
     * @param name bean对象名称
     * @param <T>  bean对象类型
     * @return bean对象
     */
    public static <T> T getBean(String name) {
        return Solon.context().getBean(name);
    }

    /**
     * 异步获取bean对象
     * 通过使用工具类包一层，避免将来的兼容性问题
     *
     * @param clz       bean对象类型
     * @param consumer  bean对象处理函数
     * @param <T>       bean对象类型
     */
    public static <T> void getBeanAsync(Class<T> clz, Consumer<T> consumer) {
        Solon.context().getBeanAsync(clz, consumer);
    }

    /**
     * 异步获取bean对象
     * 通过使用工具类包一层，避免将来的兼容性问题
     *
     * @param name      bean对象名称
     * @param consumer  bean对象处理函数
     * @param <T>       bean对象类型
     */
    public static <T> void getBeanAsync(String name, Consumer<T> consumer) {
        Solon.context().getBeanAsync(name, consumer);
    }

    /**
     * 判断类是否存在
     *
     * @param className 类名
     * @return 类是否存在
     */
    public static boolean isClassExist(String className) {
        try {
            Class.forName(className);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /**
     * 源类精确名称复制的元数据
     *
     * @param sourceFields 字段名 → 字段与忽略标记（同名字段保留声明顺序首个）
     */
    private record CopyMeta(Map<String, CopyField> sourceFields) {
    }

    /**
     * 源类字段及其 @BeanCopyIgnore 标记
     *
     * @param field   字段（已预置可访问）
     * @param ignored 是否标注 @BeanCopyIgnore
     */
    private record CopyField(Field field, boolean ignored) {
    }
}
