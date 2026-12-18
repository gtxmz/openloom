package com.openloom.core.domain;

import com.easy.query.core.annotation.ColumnIgnore;
import com.easy.query.core.annotation.Navigate;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态表注解覆盖的防漂移钉子：codefirst 建表只认标注 {@link TableColumn} 的字段，
 * 漏标在编译期无感知、要到建表时才静默缺列，故用本测试在测试期拦截。
 * <p>两条断言：</p>
 * <ol>
 * <li>{@code com.openloom.core.domain} 下每个 {@code @Table} 实体的全部持久化字段（跳过 static、
 * {@code @ColumnIgnore}、{@code @Navigate} 关联）均已标 {@code @TableColumn}；</li>
 * <li>每个 {@code @TableIndex} 的 fields 都能按属性名/下划线列名（不区分大小写）解析到实体字段。</li>
 * </ol>
 */
class EntityDynamicFieldCoverageTest {

    /**
     * 断言全部 @Table 实体的持久化字段均已标注 @TableColumn
     *
     * @throws IOException         扫描编译输出目录失败
     * @throws URISyntaxException  解析测试类 codeSource 失败
     * @throws ClassNotFoundException 实体类加载失败
     */
    @Test
    void everyPersistentFieldHasDynamicField() throws IOException, URISyntaxException, ClassNotFoundException {
        List<String> violations = new ArrayList<>();
        for (Class<?> clazz : scanDomainEntities()) {
            for (Field field : persistentFields(clazz)) {
                if (!field.isAnnotationPresent(TableColumn.class)) {
                    violations.add(clazz.getSimpleName() + "." + field.getName());
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "以下持久化字段缺少 @TableColumn（codefirst 建表会静默缺列）:\n" + String.join("\n", violations));
    }

    /**
     * 断言每个 @TableIndex 的 fields 都能解析到实体列（对齐 DynamicTableFacade.resolveIndexColumn 的解析口径）
     *
     * @throws IOException         扫描编译输出目录失败
     * @throws URISyntaxException  解析测试类 codeSource 失败
     * @throws ClassNotFoundException 实体类加载失败
     */
    @Test
    void tableIndexFieldsResolveToColumns() throws IOException, URISyntaxException, ClassNotFoundException {
        List<String> violations = new ArrayList<>();
        for (Class<?> clazz : scanDomainEntities()) {
            Map<String, Field> lookup = columnLookup(clazz);
            for (TableIndex index : clazz.getAnnotationsByType(TableIndex.class)) {
                for (String ref : index.fields()) {
                    if (!lookup.containsKey(ref.toLowerCase(Locale.ROOT))) {
                        violations.add(clazz.getSimpleName() + " @TableIndex(" + index.name() + ") fields [" + ref + "] 无法解析到列");
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "以下 @TableIndex 的 fields 无法解析到实体列:\n" + String.join("\n", violations));
    }

    /**
     * 扫描编译输出 target/classes 下 com.openloom.core.domain 包的全部 @Table 实体类
     *
     * @return 实体类列表
     * @throws IOException            目录扫描失败
     * @throws URISyntaxException     codeSource 解析失败
     * @throws ClassNotFoundException 类加载失败
     */
    private static List<Class<?>> scanDomainEntities() throws IOException, URISyntaxException, ClassNotFoundException {
        var domainUrl = EntityDynamicFieldCoverageTest.class.getClassLoader().getResource("com/openloom/core/domain");
        assertTrue(domainUrl != null, "未找到编译输出包目录 com/openloom/core/domain，请先编译 core-model");
        Path domainDir = Paths.get(domainUrl.toURI());
        List<Class<?>> entities = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(domainDir)) {
            List<String> classNames = stream
                    .filter(path -> path.toString().endsWith(".class"))
                    .filter(path -> !path.getFileName().toString().contains("$"))
                    .map(path -> toClassName(domainDir, path))
                    .toList();
            for (String name : classNames) {
                Class<?> clazz = Class.forName(name, false, EntityDynamicFieldCoverageTest.class.getClassLoader());
                if (clazz.isAnnotationPresent(Table.class)) {
                    entities.add(clazz);
                }
            }
        }
        return entities;
    }

    /**
     * 相对路径转全限定类名
     *
     * @param domainDir domain 包根目录
     * @param path      class 文件路径
     * @return 全限定类名
     */
    private static String toClassName(Path domainDir, Path path) {
        String relative = domainDir.relativize(path).toString();
        return ("com.openloom.core.domain." + relative.substring(0, relative.length() - ".class".length()))
                .replace('\\', '.').replace('/', '.');
    }

    /**
     * 收集实体继承链上的全部持久化字段（跳过 static、合成、@ColumnIgnore、@Navigate 关联）
     *
     * @param clazz 实体类
     * @return 按声明顺序的字段列表
     */
    private static List<Field> persistentFields(Class<?> clazz) {
        List<Field> result = new ArrayList<>();
        for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                if (field.isAnnotationPresent(ColumnIgnore.class) || field.isAnnotationPresent(Navigate.class)) {
                    continue;
                }
                result.add(field);
            }
        }
        return result;
    }

    /**
     * 构建「属性名/下划线列名（不区分大小写）→ 字段」的解析表
     *
     * @param clazz 实体类
     * @return 列名解析表
     */
    private static Map<String, Field> columnLookup(Class<?> clazz) {
        Map<String, Field> lookup = new LinkedHashMap<>();
        for (Field field : persistentFields(clazz)) {
            lookup.put(field.getName().toLowerCase(Locale.ROOT), field);
            lookup.putIfAbsent(underline(field.getName()).toLowerCase(Locale.ROOT), field);
        }
        return lookup;
    }

    /**
     * 驼峰转下划线列名
     *
     * @param name 驼峰属性名
     * @return 下划线列名
     */
    private static String underline(String name) {
        StringBuilder sb = new StringBuilder(name.length() + 4);
        for (char c : name.toCharArray()) {
            if (Character.isUpperCase(c)) {
                sb.append('_').append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
