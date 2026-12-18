package com.openloom.core.excel;

import com.openloom.core.excel.annotation.ExcelNotation;
import com.openloom.core.excel.annotation.ExcelColumn;
import com.openloom.core.excel.annotation.ExcelIgnore;
import com.openloom.core.excel.converter.ExcelConverter;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 列元数据解析：扫描类（含父类）上带 {@link ExcelColumn} 的字段，按 index 排序为导出/导入列。
 * <p>结果按类缓存；字段反射访问权限在解析时一次性打开。</p>
 */
public final class ExcelColumns {
    /**
     * 列元数据缓存（类 -> 列列表，按列序升序）
     */
    private static final Map<Class<?>, List<Column>> CACHE = new ConcurrentHashMap<>();

    /**
     * 工具类禁止实例化
     */
    private ExcelColumns() {
    }

    /**
     * 列元数据。
     *
     * @param field        字段（已开启反射访问）
     * @param header       表头文本
     * @param index        列号（从 0 开始）
     * @param width        列宽（字符宽，0 表示未指定）
     * @param converter    值转换器（null 表示按字段类型自动转换）
     * @param comment      表头批注文本（空串表示无批注）
     * @param commentWidth 表头批注列宽（0 表示用注解默认）
     */
    public record Column(Field field, String header, int index, int width, ExcelConverter<?> converter,
                         String comment, int commentWidth) {
    }

    /**
     * 解析指定类的列元数据。
     *
     * @param clazz 目标类
     * @return 按列序升序的列列表
     */
    public static List<Column> of(Class<?> clazz) {
        return CACHE.computeIfAbsent(clazz, ExcelColumns::resolve);
    }

    /**
     * 解析列元数据：父类字段在前、子类同名覆盖，显式 index 优先，未指定 index 的按声明顺序补空位。
     *
     * @param clazz 目标类
     * @return 列列表
     */
    private static List<Column> resolve(Class<?> clazz) {
        var hierarchy = new ArrayList<Class<?>>();
        for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
            hierarchy.add(0, current);
        }
        //同名字段以子类声明为准（LinkedHashMap 保留首次插入位置）
        var fields = new LinkedHashMap<String, Field>();
        for (var current : hierarchy) {
            for (var field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())
                        || field.isSynthetic() || field.isAnnotationPresent(ExcelIgnore.class)) {
                    continue;
                }
                if (!field.isAnnotationPresent(ExcelColumn.class)) {
                    continue;
                }
                fields.put(field.getName(), field);
            }
        }
        if (fields.isEmpty()) {
            throw new IllegalArgumentException("类[" + clazz.getName() + "]未声明任何@ExcelColumn字段");
        }
        var used = new TreeSet<Integer>();
        var indexed = new ArrayList<Column>();
        for (var field : fields.values()) {
            var annotation = field.getAnnotation(ExcelColumn.class);
            if (annotation.index() < 0) {
                continue;
            }
            if (!used.add(annotation.index())) {
                throw new IllegalArgumentException("类[" + clazz.getName() + "]存在重复的导出列序号[" + annotation.index() + "]");
            }
            indexed.add(column(field, annotation, annotation.index()));
        }
        int cursor = 0;
        for (var field : fields.values()) {
            var annotation = field.getAnnotation(ExcelColumn.class);
            if (annotation.index() >= 0) {
                continue;
            }
            while (used.contains(cursor)) {
                cursor++;
            }
            used.add(cursor);
            indexed.add(column(field, annotation, cursor));
        }
        indexed.sort((left, right) -> Integer.compare(left.index(), right.index()));
        return List.copyOf(indexed);
    }

    /**
     * 构造单列元数据。
     *
     * @param field      字段
     * @param annotation 列注解
     * @param index      列号
     * @return 列元数据
     */
    private static Column column(Field field, ExcelColumn annotation, int index) {
        field.setAccessible(true);
        var notation = field.getAnnotation(ExcelNotation.class);
        return new Column(field,
                annotation.value().isEmpty() ? field.getName() : annotation.value(),
                index,
                annotation.width(),
                converter(annotation),
                notation == null ? "" : notation.value(),
                notation == null ? 0 : notation.remarkColumnWide());
    }

    /**
     * 实例化列注解指定的转换器。
     *
     * @param annotation 列注解
     * @return 转换器实例，未指定返回 null
     */
    private static ExcelConverter<?> converter(ExcelColumn annotation) {
        var type = annotation.converter();
        if (type == ExcelConverter.Auto.class) {
            return null;
        }
        try {
            return type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("转换器[" + type.getName() + "]必须提供无参构造", e);
        }
    }
}
