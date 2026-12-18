package com.openloom.core.startup;

import com.easy.query.core.annotation.Table;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.log.LogService;

/**
 * 启动表结构同步覆盖自检：启动期建表/补列由 {@link TableSchemaSyncInitializer} 按
 * {@link TableSyncProvider} 清单统一执行，新增 {@code @Table} 实体若未登记到任一 provider，
 * 启动时会静默漏建该表，运行期才以「表不存在」暴露，故在测试期拦截。
 * <p>三条断言：</p>
 * <ol>
 * <li>core 下每个 {@code TableSyncProvider} 实现都声明了 {@code public static final Class<?>[] SYNC_TABLES}；</li>
 * <li>清单中的每个类都是 core domain 下带 {@code @Table} 的实体（防错字与误加非实体）；</li>
 * <li>core domain 下每个 {@code @Table} 实体都出现在清单并集中，或属于显式豁免集。</li>
 * </ol>
 * <p>反射只读取静态清单字段、不实例化 Service（构造会触发 BaseService 的异步取库装配）。</p>
 */
class TableSyncCoverageTest {

    /**
     * 实体包根目录
     */
    private static final String ENTITY_ROOT = "com.openloom.core.domain";
    /**
     * provider 扫描包根目录
     */
    private static final String SCAN_ROOT = "com.openloom.core";
    /**
     * 整体豁免的实体包前缀：日志与监控采样表走独立日志数据源，由 LogService 启动时自行建表
     */
    private static final Set<String> EXEMPT_PREFIXES = Set.of(ENTITY_ROOT + ".log.", ENTITY_ROOT + ".monitor.");
    /**
     * 逐个豁免的实体：日志表走独立数据源，年表/模板表无固定物理表，文件表由 openloom-standalone 负责
     */
    private static final Set<String> EXEMPT_CLASSES = Set.of(
            "com.openloom.core.domain.flow.SysBizDataChangeLogEntity",
            "com.openloom.core.domain.bizData.SysBizDataTemplateEntity",
            "com.openloom.core.domain.file.SysFileEntity",
            "com.openloom.core.domain.file.SysFilePathEntity",
            "com.openloom.core.domain.file.SysFileContextEntity");

    /**
     * 断言实体全集与 provider 清单双向一致
     *
     * @throws IOException            编译输出目录扫描失败
     * @throws ClassNotFoundException 类加载失败
     */
    @Test
    void providerTablesCoverAllDomainEntities() throws IOException, ClassNotFoundException {
        List<String> providerViolations = new ArrayList<>();
        Map<String, String> declared = collectProviderTables(providerViolations);
        assertTrue(providerViolations.isEmpty(),
                "以下 TableSyncProvider 未声明 public static final Class<?>[] SYNC_TABLES:\n"
                        + String.join("\n", providerViolations));

        List<String> invalidTables = new ArrayList<>();
        ClassLoader loader = TableSyncCoverageTest.class.getClassLoader();
        for (String name : declared.keySet()) {
            Class<?> clazz = Class.forName(name, false, loader);
            if (!clazz.isAnnotationPresent(Table.class)) {
                invalidTables.add(name + "（provider: " + declared.get(name) + "）");
            }
        }
        assertTrue(invalidTables.isEmpty(),
                "以下清单项不是 @Table 实体，请修正 provider 清单:\n" + String.join("\n", invalidTables));

        Set<String> missing = new TreeSet<>();
        for (Class<?> entity : scanTableEntities()) {
            String name = entity.getName();
            if (isExempt(name) || declared.containsKey(name)) {
                continue;
            }
            missing.add(name);
        }
        assertTrue(missing.isEmpty(),
                "以下 @Table 实体未纳入任何 TableSyncProvider 的 SYNC_TABLES（启动时不会建表/补列）:\n"
                        + String.join("\n", missing));
    }

    /**
     * 收集全部 provider 的实体清单
     *
     * @param violations 未声明清单字段的 provider 收集器
     * @return 实体全名 → 首个声明它的 provider 全名
     * @throws IOException            目录扫描失败
     */
    private static Map<String, String> collectProviderTables(List<String> violations) throws IOException {
        Map<String, String> tables = new LinkedHashMap<>();
        for (Class<?> provider : scanProviders()) {
            Field field;
            try {
                field = provider.getField("SYNC_TABLES");
            } catch (NoSuchFieldException e) {
                violations.add(provider.getName());
                continue;
            }
            try {
                for (Class<?> entity : (Class<?>[]) field.get(null)) {
                    tables.putIfAbsent(entity.getName(), provider.getName());
                }
            } catch (IllegalAccessException e) {
                violations.add(provider.getName() + "（SYNC_TABLES 不可读: " + e.getMessage() + "）");
            }
        }
        return tables;
    }

    /**
     * 扫描编译输出中 core 包下的全部 TableSyncProvider 实现类。
     * <p>模块拆分后 provider 分散在 core-ai/core-biz 等多个模块，须遍历 classpath 上所有模块的
     * classes 目录，只扫 core 单模块目录会漏掉其余模块的 provider 与实体。</p>
     *
     * @return 实现类列表（不初始化）
     * @throws IOException 目录扫描失败
     */
    private static List<Class<?>> scanProviders() throws IOException {
        List<Class<?>> providers = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (Path coreDir : packageDirs("com/openloom/core")) {
            try (Stream<Path> stream = Files.walk(coreDir)) {
                List<String> classNames = stream
                        .filter(path -> path.toString().endsWith(".class"))
                        .filter(path -> !path.getFileName().toString().contains("$"))
                        .map(path -> toClassName(coreDir, path, SCAN_ROOT))
                        .toList();
                for (String name : classNames) {
                    if (!seen.add(name)) {
                        continue;
                    }
                    Class<?> clazz;
                    try {
                        clazz = Class.forName(name, false, TableSyncCoverageTest.class.getClassLoader());
                    } catch (Throwable e) {
                        //无法加载的类不可能成为 provider；若真是 provider，其声明的实体会在覆盖断言中暴露
                        continue;
                    }
                    if (TableSyncProvider.class.isAssignableFrom(clazz) && clazz != TableSyncProvider.class
                            && !clazz.isInterface() && !Modifier.isAbstract(clazz.getModifiers())) {
                        providers.add(clazz);
                    }
                }
            }
        }
        return providers;
    }

    /**
     * 扫描编译输出 target/classes 下 core domain 包的全部 @Table 实体类（跨全部模块）
     *
     * @return 实体类列表
     * @throws IOException            目录扫描失败
     * @throws ClassNotFoundException 类加载失败
     */
    private static List<Class<?>> scanTableEntities() throws IOException, ClassNotFoundException {
        List<Path> domainDirs = packageDirs(ENTITY_ROOT.replace('.', '/'));
        assertTrue(!domainDirs.isEmpty(), "未找到编译输出包目录 " + ENTITY_ROOT + "，请先编译 core-model");
        List<Class<?>> entities = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (Path domainDir : domainDirs) {
            try (Stream<Path> stream = Files.walk(domainDir)) {
                List<String> classNames = stream
                        .filter(path -> path.toString().endsWith(".class"))
                        .filter(path -> !path.getFileName().toString().contains("$"))
                        .map(path -> toClassName(domainDir, path, ENTITY_ROOT))
                        .toList();
                for (String name : classNames) {
                    if (!seen.add(name)) {
                        continue;
                    }
                    Class<?> clazz = Class.forName(name, false, TableSyncCoverageTest.class.getClassLoader());
                    if (clazz.isAnnotationPresent(Table.class)) {
                        entities.add(clazz);
                    }
                }
            }
        }
        return entities;
    }

    /**
     * classpath 上各模块编译输出目录中的指定包目录（仅取目录形式的 classes，跳过 test-classes）
     *
     * @param packagePath 包路径（斜杠分隔）
     * @return 存在的包目录列表
     */
    private static List<Path> packageDirs(String packagePath) {
        List<Path> dirs = new ArrayList<>();
        String classPath = System.getProperty("java.class.path", "");
        for (String entry : classPath.split(java.io.File.pathSeparator)) {
            if (entry.isBlank()) {
                continue;
            }
            Path classesDir = Paths.get(entry);
            if (!Files.isDirectory(classesDir)
                    || classesDir.toString().replace('\\', '/').contains("/test-classes")) {
                continue;
            }
            Path candidate = classesDir.resolve(packagePath);
            if (Files.isDirectory(candidate)) {
                dirs.add(candidate);
            }
        }
        return dirs;
    }

    /**
     * 相对路径转全限定类名
     *
     * @param rootDir     包根目录
     * @param path        class 文件路径
     * @param rootPackage 包根名
     * @return 全限定类名
     */
    private static String toClassName(Path rootDir, Path path, String rootPackage) {
        String relative = rootDir.relativize(path).toString();
        return (rootPackage + "." + relative.substring(0, relative.length() - ".class".length()))
                .replace('\\', '.').replace('/', '.');
    }

    /**
     * 实体是否属于显式豁免集
     *
     * @param className 实体全名
     * @return true=豁免启动同步覆盖
     */
    private static boolean isExempt(String className) {
        return EXEMPT_CLASSES.contains(className)
                || EXEMPT_PREFIXES.stream().anyMatch(className::startsWith);
    }
}
