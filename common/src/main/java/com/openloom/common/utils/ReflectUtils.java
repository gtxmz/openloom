package com.openloom.common.utils;

import lombok.extern.slf4j.XSlf4j;
import org.apache.poi.ss.usermodel.DateUtil;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.*;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Date;

/**
 * 反射工具类. 提供调用getter/setter方法, 访问私有变量, 调用私有方法, 获取泛型类型Class, 被AOP过的真实类等工具函数.
 *
 * @author ruoyi
 */

@SuppressWarnings("rawtypes")
@XSlf4j
public class ReflectUtils {
    private static final String SETTER_PREFIX = "set";

    private static final String GETTER_PREFIX = "get";

    private static final String CGLIB_CLASS_SEPARATOR = "$$";

    /**
     * 调用Getter方法.
     * 支持多级，如：对象名.对象名.方法
     */
    @Nullable
    public static Object invokeGetter(@NonNull Object obj, @NonNull String propertyName) {
        Object object = obj;
        for (String name : propertyName.split("\\.")) {
            String getterMethodName = GETTER_PREFIX + StringUtils.capitalize(name);
            object = invokeMethod(object, getterMethodName, new Class[]{}, new Object[]{});
        }
        return object;
    }

    /**
     * 调用Setter方法, 仅匹配方法名。
     * 支持多级，如：对象名.对象名.方法
     */

    public static <E> void invokeSetter(@NonNull Object obj, @NonNull String propertyName, @Nullable E value) {
        Object object = obj;
        String[] names = StringUtils.split(propertyName, ".");
        for (int i = 0; i < names.length; i++) {
            if (i < names.length - 1) {
                String getterMethodName = GETTER_PREFIX + StringUtils.capitalize(names[i]);
                object = invokeMethod(object, getterMethodName, new Class[]{}, new Object[]{});
            } else {
                String setterMethodName = SETTER_PREFIX + StringUtils.capitalize(names[i]);
                invokeMethodByName(object, setterMethodName, new Object[]{value});
            }
        }
    }

    /**
     * 直接读取对象属性值, 无视private/protected修饰符, 不经过getter函数.
     */
    @Nullable
    public static Object getFieldValue(@NonNull final Object obj, @NonNull final String fieldName) {
        Field field = getAccessibleField(obj, fieldName);
        if (field == null) {
            log.debug("在 [{}] 中，没有找到 [{}] 字段 ", obj.getClass(), fieldName);
            return null;
        }
        Object result = null;
        try {
            result = field.get(obj);
        } catch (IllegalAccessException e) {
            log.error("不可能抛出的异常{}", e.getMessage());
        }
        return result;
    }


    /**
     * 直接设置对象属性值, 无视private/protected修饰符, 不经过setter函数.
     */

    public static <E> void setFieldValue(@NonNull final Object obj, @NonNull final String fieldName, @Nullable final E value) {
        Field field = getAccessibleField(obj, fieldName);
        if (field == null) {
            log.debug("在 [{}] 中，没有找到 [{}] 字段 ", obj.getClass(), fieldName);
            return;
        }
        try {
            field.set(obj, value);
        } catch (IllegalAccessException e) {
            log.error("不可能抛出的异常: {}", e.getMessage());
        }
    }


    /**
     * 直接调用对象方法, 无视private/protected修饰符.
     * 用于一次性调用的情况，否则应使用getAccessibleMethod()函数获得Method后反复调用.
     * 同时匹配方法名+参数类型，
     */
    @Nullable
    public static Object invokeMethod(@Nullable final Object obj, @Nullable final String methodName, final Class<?>[] parameterTypes,
                                      final Object[] args) {
        if (obj == null || methodName == null) {
            return null;
        }
        Method method = getAccessibleMethod(obj, methodName, parameterTypes);
        if (method == null) {
            log.debug("在 [{}] 中，没有找到 [{}] 方法 ", obj.getClass(), methodName);
            return null;
        }
        try {
            return method.invoke(obj, args);
        } catch (Exception e) {
            String msg = "method: " + method + ", obj: " + obj + ", args: " + Arrays.toString(args);
            throw convertReflectionExceptionToUnchecked(msg, e);
        }
    }


    /**
     * 直接调用对象方法, 无视private/protected修饰符，
     * 用于一次性调用的情况，否则应使用getAccessibleMethodByName()函数获得Method后反复调用.
     * 只匹配函数名，如果有多个同名函数调用第一个。
     */

    @SuppressWarnings("unchecked")
    @Nullable
    public static <E> E invokeMethodByName(@NonNull final Object obj, @NonNull final String methodName, final Object[] args) {
        Method method = getAccessibleMethodByName(obj, methodName, args.length);
        if (method == null) {
            // 如果为空不报错，直接返回空。
            log.debug("在 [{}] 中，没有找到 [{}] 方法 ", obj.getClass(), methodName);
            return null;
        }
        try {
            // 类型转换（将参数数据类型转换为目标方法参数类型）
            Class<?>[] cs = method.getParameterTypes();
            for (int i = 0; i < cs.length; i++) {
                if (args[i] != null && !args[i].getClass().equals(cs[i])) {
                    if (cs[i] == String.class) {
                        args[i] = Convert.toStr(args[i]);
                        if (((String) args[i]).endsWith(".0")) {
                            args[i] = StringUtils.substringBefore((String) args[i], ".0");
                        }
                    } else if (cs[i] == Integer.class) {
                        args[i] = Convert.toInt(args[i]);
                    } else if (cs[i] == Long.class) {
                        args[i] = Convert.toLong(args[i]);
                    } else if (cs[i] == Double.class) {
                        args[i] = Convert.toDouble(args[i]);
                    } else if (cs[i] == Float.class) {
                        args[i] = Convert.toFloat(args[i]);
                    } else if (cs[i] == Date.class) {
                        if (args[i] instanceof String) {
                            args[i] = DateUtils.parseDate(args[i].toString());
                        } else if (args[i] instanceof Double) {
                            args[i] = DateUtil.getJavaDate((Double) args[i]);
                        } else if (args[i] instanceof Number) {
                            args[i] = DateUtil.getJavaDate(((Number) args[i]).doubleValue());
                        }
                    } else if (cs[i] == LocalDateTime.class) {
                        if (args[i] instanceof String) {
                            var parsedDate = DateUtils.parseDate(args[i].toString());
                            if (parsedDate != null) {
                                args[i] = LocalDateTime.parse(DateUtils.format("yyyy-MM-dd'T'HH:mm:ss", parsedDate));
                            }
                        } else if (args[i] instanceof Double) {
                            args[i] = DateUtil.getLocalDateTime((Double) args[i]);
                        } else if (args[i] instanceof Number) {
                            args[i] = DateUtil.getLocalDateTime(((Number) args[i]).doubleValue());
                        }
                    } else if (cs[i] == boolean.class || cs[i] == Boolean.class) {
                        args[i] = Convert.toBool(args[i]);
                    }
                }
            }
            return (E) method.invoke(obj, args);
        } catch (Exception e) {
            String msg = "method: " + method + ", obj: " + obj + ", args: " + Arrays.toString(args);
            throw convertReflectionExceptionToUnchecked(msg, e);
        }
    }


    /**
     * 循环向上转型, 获取对象的DeclaredField, 并强制设置为可访问.
     * 如向上转型到Object仍无法找到, 返回null.
     */
    @Nullable
    public static Field getAccessibleField(@Nullable final Object obj, @NonNull final String fieldName) {
        // 为空不报错。直接返回 null
        if (obj == null) {
            return null;
        }
        AssertUtils.notEmpty(fieldName, "fieldName can't be empty");
        for (Class<?> superClass = obj.getClass(); superClass != Object.class; superClass = superClass.getSuperclass()) {
            try {
                Field field = superClass.getDeclaredField(fieldName);
                makeAccessible(field, obj);
                return field;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }


    /**
     * 循环向上转型, 获取对象的DeclaredMethod,并强制设置为可访问.
     * 如向上转型到Object仍无法找到, 返回null.
     * 匹配函数名+参数类型。
     * 用于方法需要被多次调用的情况. 先使用本函数先取得Method,然后调用Method.invoke(Object obj, Object... args)
     */
    @Nullable
    public static Method getAccessibleMethod(@Nullable final Object obj, @NonNull final String methodName,
                                             final Class<?>... parameterTypes) {
        // 为空不报错。直接返回 null
        if (obj == null) {
            return null;
        }
        AssertUtils.notEmpty(methodName, "methodName can't be empty");
        for (Class<?> searchType = obj.getClass(); searchType != Object.class; searchType = searchType.getSuperclass()) {
            try {
                Method method = searchType.getDeclaredMethod(methodName, parameterTypes);
                makeAccessible(method, obj);
                return method;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }


    /**
     * 循环向上转型, 获取对象的DeclaredMethod,并强制设置为可访问.
     * 如向上转型到Object仍无法找到, 返回null.
     * 只匹配函数名。
     * 用于方法需要被多次调用的情况. 先使用本函数先取得Method,然后调用Method.invoke(Object obj, Object... args)
     */
    @Nullable
    public static Method getAccessibleMethodByName(@Nullable final Object obj, @NonNull final String methodName, int argsNum) {
        // 为空不报错。直接返回 null
        if (obj == null) {
            return null;
        }
        AssertUtils.notEmpty(methodName, "methodName can't be blank");
        for (Class<?> searchType = obj.getClass(); searchType != Object.class; searchType = searchType.getSuperclass()) {
            Method[] methods = searchType.getDeclaredMethods();
            for (Method method : methods) {
                if (method.getName().equals(methodName) && method.getParameterTypes().length == argsNum) {
                    makeAccessible(method, obj);
                    return method;
                }
            }
        }
        return null;
    }


    /**
     * 改变private/protected的方法为public，尽量不调用实际改动的语句，避免JDK的SecurityManager抱怨。
     */

    public static void makeAccessible(@NonNull Method method, @NonNull final Object obj) {
        if ((!Modifier.isPublic(method.getModifiers()) || !Modifier.isPublic(method.getDeclaringClass().getModifiers()))
                && !method.canAccess(obj)) {
            method.setAccessible(true);
        }
    }


    /**
     * 改变private/protected的成员变量为public，尽量不调用实际改动的语句，避免JDK的SecurityManager抱怨。
     */

    public static void makeAccessible(@NonNull Field field, @NonNull final Object obj) {
        if ((!Modifier.isPublic(field.getModifiers()) || !Modifier.isPublic(field.getDeclaringClass().getModifiers())
                || Modifier.isFinal(field.getModifiers())) && !field.canAccess(obj)) {
            field.setAccessible(true);
        }
    }


    /**
     * 通过反射, 获得Class定义中声明的父类的泛型参数的类型
     * 如无法找到, 返回Object.class.
     */
    @Nullable
    public static Class<?> getClassGenricType(@NonNull final Class clazz) {
        return getClassGenricType(clazz, 0);
    }


    /**
     * 通过反射, 获得Class定义中声明的父类的泛型参数的类型.
     * 如无法找到, 返回null
     */
    @Nullable
    public static Class<?> getClassGenricType(@NonNull final Class clazz, final int index) {
        Type genType = clazz.getGenericSuperclass();
        if (!(genType instanceof ParameterizedType)) {
            log.debug("{}'s superclass not ParameterizedType", clazz.getSimpleName());
            return null;
        }
        Type[] params = ((ParameterizedType) genType).getActualTypeArguments();
        if (index >= params.length || index < 0) {
            log.debug("Index: {}, Size of {}'s Parameterized Type: {}", index, clazz.getSimpleName(), params.length);
            return null;
        }
        if (!(params[index] instanceof Class)) {
            log.debug("{} not set the actual class on superclass generic parameter", clazz.getSimpleName());
            return null;
        }
        return (Class<?>) params[index];
    }

    @Nullable
    public static Class<?> getUserClass(@Nullable Object instance) {
        if (instance == null) {
            return null;
        }
        Class clazz = instance.getClass();
        //如果是内部类则获取其父类
        if (clazz.getName().contains(CGLIB_CLASS_SEPARATOR)) {
            Class<?> superClass = clazz.getSuperclass();
            if (superClass != null && !Object.class.equals(superClass)) {
                return superClass;
            }
        }
        return clazz;

    }


    /**
     * 从字段类型中获取泛型的类型
     *
     * @param field 字段类型
     * @return 泛型类型
     */
    @Nullable
    public static Class<?> getGenericType(@Nullable Field field) {
        if (field == null) {
            return null;
        }
        Type genericType = field.getGenericType();
        if (genericType instanceof ParameterizedType parameterizedType) {
            Type[] typeArguments = parameterizedType.getActualTypeArguments();
            if (typeArguments.length > 0) {
                Type elementType = typeArguments[0];
                if (elementType instanceof Class) {
                    return (Class<?>) elementType;
                }
            }
        }
        return null;
    }

    /**
     * 将反射时的checked exception转换为unchecked exception.
     */
    @NonNull
    public static RuntimeException convertReflectionExceptionToUnchecked(@Nullable String msg, @NonNull Exception e) {
        if (e instanceof IllegalAccessException || e instanceof IllegalArgumentException
                || e instanceof NoSuchMethodException) {
            return new IllegalArgumentException(msg, e);
        } else if (e instanceof InvocationTargetException) {
            return new RuntimeException(msg, ((InvocationTargetException) e).getTargetException());
        }
        return new RuntimeException(msg, e);
    }


    /**
     * 判断clazz是否实现了targetInterface的接口
     */
    @Contract(value = "null,_->false;!null,null->false", pure = true)
    public static boolean isClassImplInterface(@Nullable Class<?> clazz, @Nullable Class<?> targetInterface) {
        if (clazz == null || targetInterface == null) {
            return false;
        }
        var interfaces = clazz.getInterfaces();
        return Arrays.asList(interfaces).contains(targetInterface);
    }
}
