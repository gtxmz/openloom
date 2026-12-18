package com.openloom.apt;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Filer;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedOptions;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;
import javax.tools.StandardLocation;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 平台实体索引注解处理器：编译期扫描标注 @Table 的实体类，生成实现
 * {@code com.openloom.common.index.EntityIndexProvider} 的索引类
 * （类名经 {@code -Aopenloom.index.class} 配置，未配置时使用 {@link EntityIndex#DEFAULT_GENERATED_CLASS_NAME}），
 * 包含实体类名清单（ENTITY_NAMES）与平台加密列描述（ENCRYPTED_COLUMNS，仅 {@code @Encryption}
 * 策略可映射为 AES/TOKEN 的字段），并生成 {@code META-INF/services} 注册文件供运行期 ServiceLoader 发现。
 * <p>生成发生于首个处理轮次：尽早生成，保证同编译单元对生成类的引用可在注解处理结束后的
 * 解析阶段（延迟诊断）找到符号；增量安全：本轮编译单元可能只含少量脏文件，生成前先并入输出目录中
 * 索引数据快照记录的实体名与加密列描述（IDE 增量编译会清理生成源码，快照跨编译会话持久），
 * 快照缺失时回退解析既有生成源码；本轮重新编译的类若不再是 @Table 实体，
 * 其旧条目会被移除；源码文件被整体删除的实体按 SOURCE_PATH 实际存在性清理（sourcepath 不可用时保留，
 * 运行期再按实体类是否可加载兜底）。声明支持通配注解类型：确保增量编译只含「失去 @Table 的类」或
 * 「删除实体源码」时处理器仍会执行，从而清理其旧条目。</p>
 */
@SupportedAnnotationTypes({"com.easy.query.core.annotation.Table", "*"})
@SupportedOptions({EntityIndex.MODULE_OPTION, EntityIndex.CLASS_OPTION})
public class EntityIndexProcessor extends AbstractProcessor {

    /**
     * easy-query 实体表注解
     */
    private static final String TABLE_ANNOTATION = "com.easy.query.core.annotation.Table";

    /**
     * easy-query 字段加密注解
     */
    private static final String ENCRYPTION_ANNOTATION = "com.easy.query.core.annotation.Encryption";

    /**
     * easy-query 字段列注解
     */
    private static final String COLUMN_ANNOTATION = "com.easy.query.core.annotation.Column";

    /**
     * 平台动态表字段注解（声明显式列名与明文长度）
     */
    private static final String TABLE_COLUMN_ANNOTATION = "com.openloom.core.kernel.dynamicTable.TableColumn";

    /**
     * AES 加密策略类名（与运行期 EncryptType 映射同源）
     */
    private static final String AES_STRATEGY = "com.openloom.core.strategy.AESEncryptionStrategy";

    /**
     * Token 加密策略类名（与运行期 EncryptType 映射同源）
     */
    private static final String TOKEN_STRATEGY = "com.openloom.core.strategy.FieldTokenEncryptionStrategy";

    /**
     * 生成类中实体名清单行的正则（行首字符串字面量；实体名清单每行只有单个字面量，
     * 加密列描述行含多个字面量，不会被本正则匹配）
     */
    private static final Pattern ENTITY_NAME_LINE = Pattern.compile("^\\s*\"([^\"]+)\"\\s*,?\\s*$");

    /**
     * 生成类中加密列描述行的正则（字段顺序与 {@link #renderClass} 的模板一致）
     */
    private static final Pattern ENCRYPTED_COLUMN_LINE = Pattern.compile(
            "^\\s*new EncryptedColumn\\(\"((?:[^\"\\\\]|\\\\.)*)\", \"((?:[^\"\\\\]|\\\\.)*)\", "
                    + "\"((?:[^\"\\\\]|\\\\.)*)\", \"((?:[^\"\\\\]|\\\\.)*)\", EncryptType\\.([A-Z]+), "
                    + "(null|-?\\d+)\\),\\s*$");

    /**
     * 生成类中 ENTITY_NAMES 常量声明行的正则
     */
    private static final Pattern ENTITY_NAMES_HEADER = Pattern.compile(
            "^\\s*public static final List<String> ENTITY_NAMES = List\\.of\\(\\s*$");

    /**
     * 生成类中 List.of 常量块结束行的正则
     */
    private static final Pattern LIST_BLOCK_END = Pattern.compile("^\\s*\\);\\s*$");

    /**
     * 生成类中「描述是否覆盖全部实体」标记行
     */
    private static final Pattern COMPLETE_LINE = Pattern.compile(
            "^\\s*public static final boolean ENCRYPTED_COLUMNS_COMPLETE = (true|false);\\s*$");

    /**
     * 本次编译扫描到的实体类名（binary name，排序去重）
     */
    private final Set<String> scannedNames = new TreeSet<>();

    /**
     * 本次编译扫描到的实体（binary name → 类型元素，排序）
     */
    private final Map<String, TypeElement> scannedEntities = new TreeMap<>();

    /**
     * 本次编译的根类型名（binary name）：用于移除本轮已改名/去掉 @Table 的旧索引条目
     */
    private final Set<String> touchedNames = new TreeSet<>();

    /**
     * 本次编译的根类型名（binary name）：用于探测 sourcepath 是否可用
     */
    private final Set<String> rootTypeNames = new TreeSet<>();

    /**
     * sourcepath 是否可解析本轮根类型源码：null 表示尚未探测
     */
    private Boolean sourcePathUsable;

    /**
     * 是否已完成生成（同一编译会话只生成一次）
     */
    private boolean generated;

    /**
     * 支持的源码版本（跟随编译器最新版本）
     *
     * @return 最新支持的源码版本
     */
    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    /**
     * 逐轮扫描本轮编译单元中标注 @Table 的类及其继承链上的加密字段；首个扫描轮次完成生成（后续轮不再重建）
     *
     * @param annotations 本轮出现的本处理器支持的注解类型
     * @param roundEnv    本轮处理环境
     * @return 恒 false（不声明独占注解，允许其它处理器继续处理）
     */
    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (!generated) {
            for (Element root : roundEnv.getRootElements()) {
                if (root instanceof TypeElement type) {
                    rootTypeNames.add(binaryName(type));
                }
                if (root.getKind() == ElementKind.CLASS) {
                    touchedNames.add(binaryName((TypeElement) root));
                }
            }
        }
        for (var annotation : annotations) {
            if (!annotation.getQualifiedName().contentEquals(TABLE_ANNOTATION)) {
                continue;
            }
            for (Element element : roundEnv.getElementsAnnotatedWith(annotation)) {
                if (element.getKind() == ElementKind.CLASS) {
                    var entity = (TypeElement) element;
                    var name = binaryName(entity);
                    scannedNames.add(name);
                    scannedEntities.put(name, entity);
                }
            }
        }
        if (!generated) {
            generated = true;
            generate();
        }
        return false;
    }

    /**
     * 编译选项缺失提示：未配置类名时多模块生成同名类会互相遮蔽，未配置模块标识时诊断信息退化为类名
     */
    private void warnMissingOptions() {
        if (!processingEnv.getOptions().containsKey(EntityIndex.CLASS_OPTION)) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
                    "【平台实体索引】未配置 -A" + EntityIndex.CLASS_OPTION + "，使用默认类名 "
                            + EntityIndex.DEFAULT_GENERATED_CLASS_NAME + "；多模块并包会类名冲突，请为每个接入模块配置唯一类名");
        }
        if (!processingEnv.getOptions().containsKey(EntityIndex.MODULE_OPTION)) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
                    "【平台实体索引】未配置 -A" + EntityIndex.MODULE_OPTION + "，索引诊断将以生成类名作为模块标识");
        }
    }

    /**
     * 生成索引类与 ServiceLoader 注册文件：既有生成文件中的实体名/加密列描述 ∪ 本次扫描结果，
     * 本轮重新编译的实体整组替换；删除旧文件后经 Filer 重建（createSourceFile 对已存在文件抛 FilerException，
     * 删除重建既规避该约束，又保证本轮生成的文件被编译登记）。同时标记加密列描述是否覆盖全部实体：
     * 增量编译未刷新全部旧条目时置 false，运行期据此按实体名清单反射兜底。
     */
    private void generate() {
        Filer filer = processingEnv.getFiler();
        var generatedClassName = generatedClassName();
        Path oldSource = locateOldSource(filer, generatedClassName);
        boolean oldSourceExists = oldSource != null && Files.exists(oldSource);
        Path oldData = locateIndexData(filer);
        boolean oldDataExists = oldData != null && Files.exists(oldData);
        boolean configured = processingEnv.getOptions().containsKey(EntityIndex.CLASS_OPTION)
                || processingEnv.getOptions().containsKey(EntityIndex.MODULE_OPTION);
        //无历史数据且本轮无实体：未显式接入的模块无需生成；测试编译/增量编译等辅助单元
        //在目标类已可见时也不产出空索引，否则同名空索引会遮蔽主产物
        if (!oldSourceExists && !oldDataExists && scannedEntities.isEmpty()
                && (!configured || classVisible(filer, generatedClassName))) {
            return;
        }
        warnMissingOptions();
        boolean oldParsed = false;
        boolean oldComplete = false;
        Set<String> oldNames = Set.of();
        Map<String, List<EncryptedColumn>> oldColumns = Map.of();
        //优先读取索引数据快照：IDE 增量编译会清理生成源码，输出目录中的快照仍保留全集
        if (oldDataExists) {
            try {
                var data = parseIndexData(Files.readString(oldData, StandardCharsets.UTF_8));
                oldNames = data.entityNames();
                oldColumns = data.columns();
                oldComplete = data.complete();
                oldParsed = true;
            } catch (IOException | RuntimeException e) {
                processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
                        "【平台实体索引】读取既有索引数据快照失败：" + e.getMessage());
            }
        }
        if (!oldParsed && oldSourceExists) {
            try {
                String source = Files.readString(oldSource, StandardCharsets.UTF_8);
                oldNames = parseEntityNames(source);
                oldColumns = parseEncryptedColumns(source);
                oldComplete = parseComplete(source);
                oldParsed = true;
            } catch (IOException | RuntimeException e) {
                processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
                        "【平台实体索引】读取既有生成文件失败：" + e.getMessage());
            }
        }
        //删除旧产物后重建：createSourceFile 对已存在文件抛 FilerException，删除重建既规避该约束，
        //又保证本轮生成的文件被编译登记
        deleteQuietly(oldSource);
        deleteQuietly(oldData);
        boolean hasHistory = oldSourceExists || oldDataExists;
        //旧生成文件跨编译会话保留：源码已删除的实体不会出现在本轮根类型中，需按源文件实际存在性剔除
        var staleNames = new TreeSet<String>();
        var indexedNames = new TreeSet<>(oldNames);
        indexedNames.addAll(oldColumns.keySet());
        for (String name : indexedNames) {
            if (sourceDeleted(name)) {
                staleNames.add(name);
            }
        }
        if (!staleNames.isEmpty()) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                    "【平台实体索引】移除 " + staleNames.size() + " 个源码已删除的实体索引条目");
        }
        Set<String> mergedNames = new TreeSet<>(oldNames);
        mergedNames.removeAll(staleNames);
        mergedNames.addAll(scannedNames);
        Map<String, List<EncryptedColumn>> mergedColumns = new TreeMap<>();
        oldColumns.forEach((name, columns) -> {
            if (!staleNames.contains(name)) {
                mergedColumns.put(name, columns);
            }
        });
        //本轮重新编译的类若不再是 @Table 实体，移除其旧条目（改名/去注解不残留）
        for (String touched : touchedNames) {
            if (!scannedEntities.containsKey(touched)) {
                mergedNames.remove(touched);
                mergedColumns.remove(touched);
            }
        }
        //本轮扫描到的实体整组替换旧描述，字段增删/策略变更都能收敛
        for (var entry : scannedEntities.entrySet()) {
            mergedColumns.put(entry.getKey(), scanEncryptedColumns(entry.getValue()));
        }
        //只保留仍有实体名记录的描述，防止旧文件解析异常留下孤立条目
        mergedColumns.keySet().removeIf(name -> !mergedNames.contains(name));
        //描述完整 = 全量首建，或既有索引本已完整，或旧条目已全部被本轮扫描刷新；否则运行期按实体名清单反射兜底
        var unrefreshedOldNames = new TreeSet<>(oldNames);
        unrefreshedOldNames.removeAll(staleNames);
        unrefreshedOldNames.removeAll(scannedNames);
        boolean complete = !hasHistory || (oldParsed && (oldComplete || unrefreshedOldNames.isEmpty()));
        String source = renderClass(mergedNames, mergedColumns, complete);
        try (Writer writer = filer.createSourceFile(generatedClassName).openWriter()) {
            writer.write(source);
        } catch (IOException e) {
            // Filer 拒绝创建（如旧生成文件已作为编译输入进入符号表）时回退直接写入磁盘，保证生成源码持续存在
            processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
                    "【平台实体索引】经 Filer 生成失败，回退直接写入磁盘：" + e.getMessage());
            fallbackWrite(oldSource, source);
        }
        writeIndexData(filer, mergedNames, mergedColumns, complete);
        writeServiceFile(filer, generatedClassName);
    }

    /**
     * 判断生成类是否已对本次编译可见：类路径可解析，或输出目录中已有编译产物
     *
     * @param filer              文件创建器
     * @param generatedClassName 生成类全限定名
     * @return 已可见返回 true
     */
    private boolean classVisible(Filer filer, String generatedClassName) {
        if (processingEnv.getElementUtils().getTypeElement(generatedClassName) != null) {
            return true;
        }
        try {
            var resource = filer.getResource(StandardLocation.CLASS_OUTPUT, "",
                    generatedClassName.replace('.', '/') + ".class");
            return Files.exists(Path.of(resource.toUri()));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * 删除文件（失败不处理：创建阶段会回退直接写盘）
     *
     * @param path 文件路径，可为 null
     */
    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException | RuntimeException e) {
            // 删除失败交由创建阶段的回退写盘处理
        }
    }

    /**
     * 定位输出目录中的索引数据快照（尚无快照时返回不存在的路径）
     *
     * @param filer 文件创建器
     * @return 快照路径；位置不可解析时返回 null
     */
    private static Path locateIndexData(Filer filer) {
        try {
            return Path.of(filer.getResource(StandardLocation.CLASS_OUTPUT, "",
                    EntityIndex.INDEX_DATA_FILE).toUri());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * 写入索引数据快照：跨编译会话保存实体名/加密列/完整性，作为增量编译的合并来源
     *
     * @param filer            文件创建器
     * @param entityNames      合并后的实体类名集合
     * @param encryptedColumns 实体类名 → 加密列描述
     * @param complete         加密列描述是否覆盖全部实体
     */
    private void writeIndexData(Filer filer, Set<String> entityNames,
                                Map<String, List<EncryptedColumn>> encryptedColumns, boolean complete) {
        writeResource(filer, EntityIndex.INDEX_DATA_FILE, renderIndexData(entityNames, encryptedColumns, complete),
                "索引数据快照");
    }

    /**
     * 生成 ServiceLoader 注册文件（先删除既有文件再经 Filer 创建，失败回退直接写入 CLASS_OUTPUT）
     *
     * @param filer              文件创建器
     * @param generatedClassName 索引类全限定名
     */
    private void writeServiceFile(Filer filer, String generatedClassName) {
        writeResource(filer, EntityIndex.SERVICE_FILE, generatedClassName + "\n", "ServiceLoader 注册文件");
    }

    /**
     * 向输出目录写入资源：先删除既有文件再经 Filer 创建（增量编译下避免 FilerException），
     * 仍失败时直接写入磁盘
     *
     * @param filer       文件创建器
     * @param path        相对输出目录的资源路径
     * @param content     资源内容
     * @param description 资源描述（诊断用）
     */
    private void writeResource(Filer filer, String path, String content, String description) {
        try {
            Files.deleteIfExists(Path.of(filer.getResource(StandardLocation.CLASS_OUTPUT, "", path).toUri()));
        } catch (IOException | RuntimeException e) {
            // 尚无旧文件或位置不可解析：继续尝试创建
        }
        try (Writer writer = filer.createResource(StandardLocation.CLASS_OUTPUT, "", path).openWriter()) {
            writer.write(content);
            return;
        } catch (IOException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
                    "【平台实体索引】经 Filer 生成" + description + "失败，回退直接写入磁盘：" + e.getMessage());
        }
        try {
            var target = Path.of(filer.getResource(StandardLocation.CLASS_OUTPUT, "", path).toUri());
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            Files.writeString(target, content, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                    "【平台实体索引】" + description + "写入失败：" + e.getMessage());
        }
    }

    /**
     * 判断旧索引条目对应的源文件是否已删除：binary name 去掉内部类后缀后按包路径推导顶层源文件，
     * 经 Filer 的 SOURCE_PATH 查找；sourcepath 不可用时保留条目，由运行期实体类可加载性校验兜底
     *
     * @param binaryName 实体 binary name
     * @return 源文件确定不存在时返回 true
     */
    private boolean sourceDeleted(String binaryName) {
        if (!sourcePathUsable()) {
            return false;
        }
        var nested = binaryName.indexOf('$');
        var topLevel = nested >= 0 ? binaryName.substring(0, nested) : binaryName;
        try {
            processingEnv.getFiler().getResource(StandardLocation.SOURCE_PATH, "",
                    topLevel.replace('.', '/') + ".java");
            return false;
        } catch (FileNotFoundException e) {
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * 探测 sourcepath 是否可解析本轮根类型源码：IDE 增量编译等场景可能未配置 sourcepath，
     * 此时无法判定文件缺失，探测不可用后所有旧条目一律保留
     *
     * @return sourcepath 可用返回 true
     */
    private boolean sourcePathUsable() {
        if (sourcePathUsable != null) {
            return sourcePathUsable;
        }
        for (String name : rootTypeNames) {
            var nested = name.indexOf('$');
            var topLevel = nested >= 0 ? name.substring(0, nested) : name;
            try {
                processingEnv.getFiler().getResource(StandardLocation.SOURCE_PATH, "",
                        topLevel.replace('.', '/') + ".java");
                sourcePathUsable = true;
                return true;
            } catch (IOException | RuntimeException e) {
                // 该根类型不在 sourcepath 中：继续尝试其它根类型
            }
        }
        sourcePathUsable = false;
        return false;
    }

    /**
     * 扫描单个实体继承链上的平台加密列：子类同名字段覆盖父类；仅取 @Encryption 策略可映射为 AES/TOKEN 的字段；
     * 列名/明文长读取口径与运行期 DynamicTableFacade.platformEncryptedColumns 完全一致
     *
     * @param entity 实体类型
     * @return 加密列描述（字段顺序：子类声明在前，父类在后；无加密列时为空列表）
     */
    private List<EncryptedColumn> scanEncryptedColumns(TypeElement entity) {
        var tableName = resolveTableName(entity);
        if (tableName == null) {
            return List.of();
        }
        var entityName = binaryName(entity);
        var fields = new LinkedHashMap<String, VariableElement>();
        for (var current = entity; current != null; current = superclass(current)) {
            for (var enclosed : current.getEnclosedElements()) {
                if (enclosed.getKind() != ElementKind.FIELD
                        || enclosed.getModifiers().contains(Modifier.STATIC)) {
                    continue;
                }
                fields.putIfAbsent(enclosed.getSimpleName().toString(), (VariableElement) enclosed);
            }
        }
        var columns = new ArrayList<EncryptedColumn>();
        for (var field : fields.values()) {
            var encryption = findAnnotation(field, ENCRYPTION_ANNOTATION);
            if (encryption == null) {
                continue;
            }
            var encryptType = encryptTypeOf(encryption);
            if (encryptType == null) {
                continue;
            }
            var tableColumn = findAnnotation(field, TABLE_COLUMN_ANNOTATION);
            var eqColumn = findAnnotation(field, COLUMN_ANNOTATION);
            columns.add(new EncryptedColumn(entityName, tableName, field.getSimpleName().toString(),
                    explicitColumnName(tableColumn, eqColumn), encryptType, plainLength(tableColumn, eqColumn)));
        }
        return columns;
    }

    /**
     * 解析实体（含父类链）上的 easy-query @Table 表名；首个 @Table 的 value 为空时返回 null（与运行期口径一致）
     *
     * @param entity 实体类型
     * @return 物理表名；未标注 @Table 或表名为空返回 null
     */
    private String resolveTableName(TypeElement entity) {
        for (var current = entity; current != null; current = superclass(current)) {
            var table = findAnnotation(current, TABLE_ANNOTATION);
            if (table != null) {
                var value = (String) annotationValue(table, "value");
                return value == null || value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    /**
     * 解析字段的显式列名：@TableColumn.name 优先，其次 @Column.value；均为空时返回空串（运行期按 NameConversion 解析）
     *
     * @param tableColumn 字段上的平台 @TableColumn 注解，可为 null
     * @param eqColumn    字段上的 easy-query @Column 注解，可为 null
     * @return 显式列名；无显式列名返回空串
     */
    private String explicitColumnName(AnnotationMirror tableColumn, AnnotationMirror eqColumn) {
        if (tableColumn != null) {
            var name = (String) annotationValue(tableColumn, "name");
            if (name != null && !name.isEmpty()) {
                return name;
            }
        }
        if (eqColumn != null) {
            var value = (String) annotationValue(eqColumn, "value");
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    /**
     * 解析字段声明的明文长度：@TableColumn.length ≥ 0 优先，其次 @Column.length；均未声明返回 null
     *
     * @param tableColumn 字段上的平台 @TableColumn 注解，可为 null
     * @param eqColumn    字段上的 easy-query @Column 注解，可为 null
     * @return 明文长度；未声明返回 null
     */
    private Integer plainLength(AnnotationMirror tableColumn, AnnotationMirror eqColumn) {
        if (tableColumn != null) {
            var length = (Integer) annotationValue(tableColumn, "length");
            if (length >= 0) {
                return length;
            }
        }
        if (eqColumn != null) {
            var length = (Integer) annotationValue(eqColumn, "length");
            if (length >= 0) {
                return length;
            }
        }
        return null;
    }

    /**
     * 映射 @Encryption.strategy 为 AES/TOKEN；未知策略按不加密处理（与运行期 fail-safe 口径一致）
     *
     * @param encryption @Encryption 注解
     * @return AES/TOKEN；无法映射返回 null
     */
    private String encryptTypeOf(AnnotationMirror encryption) {
        var strategy = annotationValue(encryption, "strategy");
        if (!(strategy instanceof TypeMirror type) || type.getKind() != TypeKind.DECLARED) {
            return null;
        }
        var element = ((DeclaredType) type).asElement();
        if (!(element instanceof TypeElement strategyType)) {
            return null;
        }
        var name = strategyType.getQualifiedName().toString();
        if (AES_STRATEGY.equals(name)) {
            return "AES";
        }
        if (TOKEN_STRATEGY.equals(name)) {
            return "TOKEN";
        }
        return null;
    }

    /**
     * 查找元素上的指定全限定名注解
     *
     * @param element        元素
     * @param annotationName 注解全限定名
     * @return 注解镜像；不存在返回 null
     */
    private static AnnotationMirror findAnnotation(Element element, String annotationName) {
        for (var mirror : element.getAnnotationMirrors()) {
            var annotationElement = mirror.getAnnotationType().asElement();
            if (annotationElement instanceof TypeElement type
                    && type.getQualifiedName().contentEquals(annotationName)) {
                return mirror;
            }
        }
        return null;
    }

    /**
     * 读取注解属性值（含默认值）
     *
     * @param mirror 注解镜像
     * @param name   属性名
     * @return 属性值；属性不存在返回 null
     */
    private Object annotationValue(AnnotationMirror mirror, String name) {
        for (var entry : processingEnv.getElementUtils().getElementValuesWithDefaults(mirror).entrySet()) {
            if (entry.getKey().getSimpleName().contentEquals(name)) {
                return entry.getValue().getValue();
            }
        }
        return null;
    }

    /**
     * 取类的父类类型元素（Object/接口/无父类返回 null）
     *
     * @param type 类型元素
     * @return 父类类型元素
     */
    private static TypeElement superclass(TypeElement type) {
        var superType = type.getSuperclass();
        if (superType.getKind() != TypeKind.DECLARED) {
            return null;
        }
        var element = ((DeclaredType) superType).asElement();
        return element instanceof TypeElement typeElement ? typeElement : null;
    }

    /**
     * 取类型的 binary name（与运行期 Class#getName 一致）
     *
     * @param type 类型元素
     * @return binary name
     */
    private String binaryName(TypeElement type) {
        return processingEnv.getElementUtils().getBinaryName(type).toString();
    }

    /**
     * 生成类的全限定名：读取 -Aopenloom.index.class，未配置时使用默认名
     *
     * @return 生成类全限定名
     */
    private String generatedClassName() {
        var configured = processingEnv.getOptions().get(EntityIndex.CLASS_OPTION);
        return configured == null || configured.isBlank()
                ? EntityIndex.DEFAULT_GENERATED_CLASS_NAME : configured.trim();
    }

    /**
     * 模块标识：读取 -Aopenloom.index.module，未配置时退化为生成类全限定名
     *
     * @return 模块标识
     */
    private String moduleId() {
        var configured = processingEnv.getOptions().get(EntityIndex.MODULE_OPTION);
        return configured == null || configured.isBlank() ? generatedClassName() : configured.trim();
    }

    /**
     * 定位磁盘上的旧生成源码（经 Filer 的 SOURCE_OUTPUT 输出位置解析；尚无旧文件时返回 null）
     *
     * @param filer              本处理器的文件创建器
     * @param generatedClassName 生成类全限定名
     * @return 旧生成源码路径；尚不存在时返回 null
     */
    private static Path locateOldSource(Filer filer, String generatedClassName) {
        try {
            var resource = filer.getResource(StandardLocation.SOURCE_OUTPUT, "",
                    generatedClassName.replace('.', '/') + ".java");
            return Path.of(resource.toUri());
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * 解析既有生成源码中记录的实体类名：仅在 ENTITY_NAMES 常量块内逐行匹配行首字符串字面量，
     * 避免把生成类中其它字符串清单误认为实体名
     *
     * @param source 既有生成源码内容
     * @return 解析出的实体类名集合
     */
    private static Set<String> parseEntityNames(String source) {
        Set<String> names = new TreeSet<>();
        var inBlock = false;
        for (String line : source.lines().toList()) {
            if (!inBlock) {
                if (ENTITY_NAMES_HEADER.matcher(line).matches()) {
                    inBlock = true;
                }
                continue;
            }
            if (LIST_BLOCK_END.matcher(line).matches()) {
                break;
            }
            var matcher = ENTITY_NAME_LINE.matcher(line);
            if (matcher.matches()) {
                names.add(unescape(matcher.group(1)));
            }
        }
        return names;
    }

    /**
     * 解析既有生成源码中记录的加密列描述（逐行匹配 new EncryptedColumn(...) 模板）
     *
     * @param source 既有生成源码内容
     * @return 实体类名 → 加密列描述列表（按生成文件顺序）
     */
    private static Map<String, List<EncryptedColumn>> parseEncryptedColumns(String source) {
        Map<String, List<EncryptedColumn>> byEntity = new TreeMap<>();
        for (String line : source.lines().toList()) {
            var matcher = ENCRYPTED_COLUMN_LINE.matcher(line);
            if (!matcher.matches()) {
                continue;
            }
            var encryptType = matcher.group(5);
            if (!"AES".equals(encryptType) && !"TOKEN".equals(encryptType)) {
                continue;
            }
            var entityName = unescape(matcher.group(1));
            var plainLength = "null".equals(matcher.group(6)) ? null : Integer.valueOf(matcher.group(6));
            byEntity.computeIfAbsent(entityName, name -> new ArrayList<>())
                    .add(new EncryptedColumn(entityName, unescape(matcher.group(2)), unescape(matcher.group(3)),
                            unescape(matcher.group(4)), encryptType, plainLength));
        }
        return byEntity;
    }

    /**
     * 解析既有生成源码中的「描述是否覆盖全部实体」标记；无标记（旧格式/解析异常）按不完整处理
     *
     * @param source 既有生成源码内容
     * @return 标记为 true 时返回 true
     */
    private static boolean parseComplete(String source) {
        return source.lines().anyMatch(line -> {
            var matcher = COMPLETE_LINE.matcher(line);
            return matcher.matches() && "true".equals(matcher.group(1));
        });
    }

    /**
     * 渲染索引数据快照：E=实体名、C=加密列描述、P=完整性标记（值经 Java 字面量转义，制表符分隔）
     *
     * @param entityNames      合并后的实体类名集合
     * @param encryptedColumns 实体类名 → 加密列描述
     * @param complete         加密列描述是否覆盖全部实体
     * @return 快照内容
     */
    private static String renderIndexData(Set<String> entityNames,
                                          Map<String, List<EncryptedColumn>> encryptedColumns, boolean complete) {
        var sb = new StringBuilder(64 + entityNames.size() * 48);
        sb.append("V1\n");
        for (String name : entityNames) {
            sb.append("E\t").append(escape(name)).append('\n');
        }
        for (var columns : encryptedColumns.values()) {
            for (var column : columns) {
                sb.append("C\t")
                        .append(escape(column.entityName())).append('\t')
                        .append(escape(column.tableName())).append('\t')
                        .append(escape(column.fieldName())).append('\t')
                        .append(escape(column.explicitColumnName())).append('\t')
                        .append(column.encryptType()).append('\t')
                        .append(column.plainLength() == null ? "" : column.plainLength().toString())
                        .append('\n');
            }
        }
        sb.append("P\t").append(complete).append('\n');
        return sb.toString();
    }

    /**
     * 解析索引数据快照（无法识别的行忽略）
     *
     * @param data 快照内容
     * @return 实体名、加密列描述与完整性标记
     */
    private static IndexData parseIndexData(String data) {
        Set<String> entityNames = new TreeSet<>();
        Map<String, List<EncryptedColumn>> columns = new TreeMap<>();
        var complete = false;
        for (String line : data.lines().toList()) {
            if (line.startsWith("E\t")) {
                entityNames.add(unescape(line.substring(2)));
                continue;
            }
            if (line.startsWith("C\t")) {
                var parts = line.split("\t", -1);
                if (parts.length < 7) {
                    continue;
                }
                var encryptType = parts[5];
                if (!"AES".equals(encryptType) && !"TOKEN".equals(encryptType)) {
                    continue;
                }
                var entityName = unescape(parts[1]);
                var plainLength = parts[6].isEmpty() ? null : Integer.valueOf(parts[6]);
                columns.computeIfAbsent(entityName, name -> new ArrayList<>())
                        .add(new EncryptedColumn(entityName, unescape(parts[2]), unescape(parts[3]),
                                unescape(parts[4]), encryptType, plainLength));
                continue;
            }
            if (line.startsWith("P\t")) {
                complete = "true".equals(line.substring(2));
            }
        }
        return new IndexData(entityNames, columns, complete);
    }

    /**
     * 兜底直接写入磁盘（生成源码供 IDE 解析与下次编译吸收；本轮编译产物仍以编译输入中的旧版本为准）
     *
     * @param target 目标路径（既有生成源码路径）
     * @param source 生成类完整源码
     */
    private void fallbackWrite(Path target, String source) {
        if (target == null) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                    "【平台实体索引】生成失败且无既有文件可回退，请执行完整构建");
            return;
        }
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, source, StandardCharsets.UTF_8);
        } catch (IOException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                    "【平台实体索引】回退写入磁盘失败：" + e.getMessage());
        }
    }

    /**
     * 渲染实体索引类源码（实现运行期索引提供者接口，并保留原有静态常量以兼容既有引用）
     *
     * @param entityNames      合并后的实体类名集合
     * @param encryptedColumns 实体类名 → 加密列描述（按键排序，列表保持字段顺序）
     * @param complete         加密列描述是否覆盖全部实体
     * @return 生成类完整源码
     */
    private String renderClass(Set<String> entityNames, Map<String, List<EncryptedColumn>> encryptedColumns,
                               boolean complete) {
        String fqcn = generatedClassName();
        int split = fqcn.lastIndexOf('.');
        String packageName = split < 0 ? "" : fqcn.substring(0, split);
        String simpleName = split < 0 ? fqcn : fqcn.substring(split + 1);
        var columns = new ArrayList<EncryptedColumn>();
        encryptedColumns.values().forEach(columns::addAll);
        var sb = new StringBuilder(1024 + entityNames.size() * 48 + columns.size() * 240);
        if (!packageName.isEmpty()) {
            sb.append("package ").append(packageName).append(";\n\n");
        }
        sb.append("import com.openloom.common.index.EncryptedColumnSpec;\n");
        sb.append("import com.openloom.common.index.EntityIndexProvider;\n");
        sb.append("import com.openloom.core.domain.bizDesign.EncryptType;\n");
        sb.append("import java.util.List;\n\n");
        sb.append("/**\n");
        sb.append(" * 平台实体索引：全部标注 com.easy.query.core.annotation.Table 的实体类名清单与平台加密列描述，\n");
        sb.append(" * 由 openloom-apt 编译期扫描生成，请勿手工编辑。\n");
        sb.append(" */\n");
        sb.append("public final class ").append(simpleName).append(" implements EntityIndexProvider {\n\n");
        sb.append("    /**\n");
        sb.append("     * 模块标识（-A").append(EntityIndex.MODULE_OPTION).append("）\n");
        sb.append("     */\n");
        sb.append("    public static final String MODULE_ID = \"").append(escape(moduleId())).append("\";\n\n");
        sb.append("    /**\n");
        sb.append("     * 平台全部实体类名（binary name）\n");
        sb.append("     */\n");
        sb.append("    public static final List<String> ENTITY_NAMES = List.of(\n");
        var namesIterator = entityNames.iterator();
        while (namesIterator.hasNext()) {
            sb.append("            \"").append(escape(namesIterator.next())).append('"');
            if (namesIterator.hasNext()) {
                sb.append(',');
            }
            sb.append('\n');
        }
        sb.append("    );\n\n");
        sb.append("    /**\n");
        sb.append("     * 平台加密列描述：仅 @Encryption 策略可映射为 AES/TOKEN 的字段；\n");
        sb.append("     * explicitColumnName 为空表示列名按运行时 NameConversion 由 fieldName 解析。\n");
        sb.append("     */\n");
        if (columns.isEmpty()) {
            sb.append("    public static final List<EncryptedColumn> ENCRYPTED_COLUMNS = List.of();\n\n");
        } else {
            sb.append("    public static final List<EncryptedColumn> ENCRYPTED_COLUMNS = List.of(\n");
            for (int i = 0; i < columns.size(); i++) {
                var column = columns.get(i);
                sb.append("            new EncryptedColumn(\"")
                        .append(escape(column.entityName())).append("\", \"")
                        .append(escape(column.tableName())).append("\", \"")
                        .append(escape(column.fieldName())).append("\", \"")
                        .append(escape(column.explicitColumnName())).append("\", EncryptType.")
                        .append(column.encryptType()).append(", ")
                        .append(column.plainLength() == null ? "null" : column.plainLength().toString())
                        .append(i == columns.size() - 1 ? ")\n" : "),\n");
            }
            sb.append("    );\n\n");
        }
        sb.append("    /**\n");
        sb.append("     * 加密列描述是否覆盖 ENTITY_NAMES 全部实体：false 表示增量编译未刷新全部实体，\n");
        sb.append("     * 运行期需按实体名清单反射兜底。\n");
        sb.append("     */\n");
        sb.append("    public static final boolean ENCRYPTED_COLUMNS_COMPLETE = ").append(complete).append(";\n\n");
        sb.append("    /**\n");
        sb.append("     * 平台加密列描述（运行期索引口径，加密方式为字符串）\n");
        sb.append("     */\n");
        if (columns.isEmpty()) {
            sb.append("    public static final List<EncryptedColumnSpec> ENCRYPTED_COLUMN_SPECS = List.of();\n\n");
        } else {
            sb.append("    public static final List<EncryptedColumnSpec> ENCRYPTED_COLUMN_SPECS = List.of(\n");
            for (int i = 0; i < columns.size(); i++) {
                var column = columns.get(i);
                sb.append("            new EncryptedColumnSpec(\"")
                        .append(escape(column.entityName())).append("\", \"")
                        .append(escape(column.tableName())).append("\", \"")
                        .append(escape(column.fieldName())).append("\", \"")
                        .append(escape(column.explicitColumnName())).append("\", \"")
                        .append(column.encryptType()).append("\", ")
                        .append(column.plainLength() == null ? "null" : column.plainLength().toString())
                        .append(i == columns.size() - 1 ? ")\n" : "),\n");
            }
            sb.append("    );\n\n");
        }
        sb.append("    /**\n");
        sb.append("     * 平台加密列描述（entityName 供增量编译合并，运行期不使用）\n");
        sb.append("     */\n");
        sb.append("    public record EncryptedColumn(String entityName, String tableName, String fieldName,\n");
        sb.append("                                  String explicitColumnName, EncryptType encryptType, Integer plainLength) {\n");
        sb.append("    }\n\n");
        sb.append("    /**\n");
        sb.append("     * 模块标识\n");
        sb.append("     *\n");
        sb.append("     * @return 模块标识\n");
        sb.append("     */\n");
        sb.append("    @Override\n");
        sb.append("    public String moduleId() {\n");
        sb.append("        return MODULE_ID;\n");
        sb.append("    }\n\n");
        sb.append("    /**\n");
        sb.append("     * 模块内全部实体类名\n");
        sb.append("     *\n");
        sb.append("     * @return 实体类名清单\n");
        sb.append("     */\n");
        sb.append("    @Override\n");
        sb.append("    public List<String> entityNames() {\n");
        sb.append("        return ENTITY_NAMES;\n");
        sb.append("    }\n\n");
        sb.append("    /**\n");
        sb.append("     * 模块内全部加密列描述\n");
        sb.append("     *\n");
        sb.append("     * @return 加密列描述清单\n");
        sb.append("     */\n");
        sb.append("    @Override\n");
        sb.append("    public List<EncryptedColumnSpec> encryptedColumns() {\n");
        sb.append("        return ENCRYPTED_COLUMN_SPECS;\n");
        sb.append("    }\n\n");
        sb.append("    /**\n");
        sb.append("     * 加密列描述是否覆盖全部实体\n");
        sb.append("     *\n");
        sb.append("     * @return 覆盖全部实体返回 true\n");
        sb.append("     */\n");
        sb.append("    @Override\n");
        sb.append("    public boolean encryptedColumnsComplete() {\n");
        sb.append("        return ENCRYPTED_COLUMNS_COMPLETE;\n");
        sb.append("    }\n\n");
        sb.append("}\n");
        return sb.toString();
    }

    /**
     * Java 字符串字面量转义（生成源码用）
     *
     * @param value 原始值
     * @return 转义后的字面量内容
     */
    private static String escape(String value) {
        var sb = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20 || c > 0x7e) {
                        sb.append("\\u").append(String.format(Locale.ROOT, "%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    /**
     * Java 字符串字面量反转义（读取旧生成文件用）
     *
     * @param value 转义后的字面量内容
     * @return 原始值
     */
    private static String unescape(String value) {
        if (value.indexOf('\\') < 0) {
            return value;
        }
        var sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (++i >= value.length()) {
                throw new IllegalArgumentException("非法转义结尾");
            }
            char next = value.charAt(i);
            switch (next) {
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case '"' -> sb.append('"');
                case '\'' -> sb.append('\'');
                case '\\' -> sb.append('\\');
                case 'u' -> {
                    if (i + 4 >= value.length()) {
                        throw new IllegalArgumentException("非法 Unicode 转义");
                    }
                    sb.append((char) Integer.parseInt(value.substring(i + 1, i + 5), 16));
                    i += 4;
                }
                default -> throw new IllegalArgumentException("非法转义: \\" + next);
            }
        }
        return sb.toString();
    }

    /**
     * 处理器内部加密列描述（生成前中间态；生成源码中的类型为 PlatformEntityIndex.EncryptedColumn）
     */
    private record EncryptedColumn(String entityName, String tableName, String fieldName,
                                   String explicitColumnName, String encryptType, Integer plainLength) {
    }

    /**
     * 索引数据快照内容
     *
     * @param entityNames 实体类名集合
     * @param columns     实体类名 → 加密列描述
     * @param complete    加密列描述是否覆盖全部实体
     */
    private record IndexData(Set<String> entityNames, Map<String, List<EncryptedColumn>> columns, boolean complete) {
    }
}
