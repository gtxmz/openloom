package com.openloom.core.service.impl.schema;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.Encryption;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.basic.extension.encryption.EncryptionStrategy;
import com.easy.query.core.configuration.nameconversion.NameConversion;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.domain.dyapi.SysDynamicApiVersionEntity;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceEntity;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.strategy.AESEncryptionStrategy;
import com.openloom.core.strategy.FieldTokenEncryptionStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.service.impl.bizData.FieldEncryptor;

/**
 * 加密列长度放大口径的防漂移钉子。
 * <p>背景：加密字段的 {@link TableColumn#length()} 表达明文长度，建表/补列/类型比对/扩容统一走
 * {@link DynamicTableFacade#toColumn}——按加密策略经 {@link FieldEncryptor#columnLength} 放大为物理列长，
 * 放大后超过当前方言 varchar 上限时降级长文本（{@link DynamicDatabase#columnType}）。本测试钉住：</p>
 * <ol>
 * <li>{@link DynamicTableFacade#encryptTypeOf} 的策略映射（内置策略识别、未知策略 fail-safe 不放大）；</li>
 * <li>现有实体加密列经 entityColumns 输出的是放大后的物理长度（含非加密对照与 LONG_TEXT 不放大）；</li>
 * <li>全实体不变量：每个「@Encryption + kind=STRING + 声明长度」字段的列长恒等于按策略换算的放大值；</li>
 * <li>方言降级边界（明文 2000 的 AES 列 10704、H2 上限 2048 边界等）；</li>
 * <li>{@link DynamicTableFacade#platformEncryptedColumns} 的解析口径（六实体精确输出、TOKEN 策略同入选、列名优先级与大小写去重、子类覆盖）。</li>
 * </ol>
 */
class EncryptedColumnAmplifyTest {

    /**
     * 策略映射用例字段（仅承载注解供反射读取；测试类非 @Table 实体，不参与任何建表）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)
    private String aesField;
    /**
     * 策略映射用例字段（Token 策略，暂无实体使用）
     */
    @Encryption(strategy = FieldTokenEncryptionStrategy.class)
    private String tokenField;
    /**
     * 策略映射用例字段（未知自定义策略）
     */
    @Encryption(strategy = UnknownStrategy.class)
    private String unknownField;
    /**
     * 策略映射用例字段（无 @Encryption 注解）
     */
    private String plainField;

    /**
     * 未知自定义策略：encryptTypeOf 按不加密处理（fail-safe 不放大）
     */
    @SuppressWarnings("deprecation")
    static class UnknownStrategy implements EncryptionStrategy {
        @Override
        public Object encrypt(Class<?> entityClass, String propertyName, Object plaintext) {
            return plaintext;
        }

        @Override
        public Object decrypt(Class<?> entityClass, String propertyName, Object ciphertext) {
            return ciphertext;
        }
    }

    /**
     * 列名与明文长解析用例实体（非 @Table 实体，仅供反射读取）：@TableColumn.name 优先、@Column.value 次之、末位字段名；
     * 列名仅大小写不同的字段小写归一后去重（保留首个）；明文长 @TableColumn.length 优先、@Column.length 回落、均未声明为 null
     */
    static class NamingEntity {
        /**
         * 显式 @TableColumn.name 列名
         */
        @Encryption(strategy = AESEncryptionStrategy.class)
        @TableColumn(name = "explicit_col", kind = DynamicColumnKind.STRING)
        private String named;
        /**
         * easy-query @Column.value 列名
         */
        @Encryption(strategy = AESEncryptionStrategy.class)
        @Column(value = "eq_col")
        private String eqNamed;
        /**
         * 大小写去重用例（列名 Secret，小写归一后保留）
         */
        @Encryption(strategy = AESEncryptionStrategy.class)
        @Column(value = "Secret")
        private String upper;
        /**
         * 大小写去重用例（列名 secret，与上一字段小写归一后同列，被跳过）
         */
        @Encryption(strategy = AESEncryptionStrategy.class)
        @Column(value = "secret")
        private String lower;
        /**
         * 明文长回落用例（未标 @TableColumn，明文长走 easy-query @Column.length）
         */
        @Encryption(strategy = AESEncryptionStrategy.class)
        @Column(value = "eq_len_col", length = 64)
        private String eqLen;
    }

    /**
     * 子类覆盖用例父类：声明加密字段 secret
     */
    static class EncryptedParent {
        /**
         * 父类加密字段（被子类同名字段覆盖时以子类声明为准）
         */
        @Encryption(strategy = AESEncryptionStrategy.class)
        private String secret;
    }

    /**
     * 子类覆盖用例：无 @Encryption 同名字段覆盖父类加密声明（解析不含该列，与建表 DDL 生效字段口径一致）
     */
    static class PlainChild extends EncryptedParent {
        /**
         * 覆盖父类加密声明的非加密字段
         */
        private String secret;
    }

    /**
     * 子类覆盖用例：同名字段改标 TOKEN（解析结果以子类声明为准）
     */
    static class TokenChild extends EncryptedParent {
        /**
         * 覆盖父类加密声明的 TOKEN 字段
         */
        @Encryption(strategy = FieldTokenEncryptionStrategy.class)
        private String secret;
    }

    /**
     * 策略映射：内置 AES/TOKEN 识别，未知策略与无注解按 NONE（不放大）
     *
     * @throws NoSuchFieldException 用例字段缺失（测试类被改动）
     */
    @Test
    void encryptTypeOfMapsStrategies() throws NoSuchFieldException {
        assertEquals(EncryptType.AES, DynamicTableFacade.encryptTypeOf(annotation("aesField")));
        assertEquals(EncryptType.TOKEN, DynamicTableFacade.encryptTypeOf(annotation("tokenField")));
        assertEquals(EncryptType.NONE, DynamicTableFacade.encryptTypeOf(annotation("unknownField")));
        assertEquals(EncryptType.NONE, DynamicTableFacade.encryptTypeOf(annotation("plainField")));
        assertEquals(EncryptType.NONE, DynamicTableFacade.encryptTypeOf(null));
    }

    /**
     * 现有实体加密列输出的物理列长（明文 → AES 放大：32→208、50→304、100→572、500→2704、2000→10704）
     *
     * @throws Exception 反射调用 entityColumns 失败
     */
    @Test
    void entityEncryptedColumnsAreAmplified() throws Exception {
        assertEquals(208, columnLengthOf(SysUserEntity.class, "totpSecret"));
        assertEquals(208, columnLengthOf(SysAdminEntity.class, "totpSecret"));
        assertEquals(304, columnLengthOf(SysCompEntity.class, "domainUserName"));
        assertEquals(304, columnLengthOf(SysCompEntity.class, "domainUserPwd"));
        assertEquals(10704, columnLengthOf(SysDynamicDataSourceEntity.class, "jdbcUrl"));
        assertEquals(572, columnLengthOf(SysDynamicDataSourceEntity.class, "username"));
        assertEquals(572, columnLengthOf(SysDynamicDataSourceEntity.class, "password"));
        assertEquals(2704, columnLengthOf(SysAiModelEntity.class, "apiKey"));
    }

    /**
     * 平台加密列解析：六实体加密列清单精确输出（列名 + 方式 + 声明明文长；NameConversion=null 口径下列名=字段名，
     * 动态接口脚本为长文本未声明长度 → 明文长为 null 走反推回退）
     */
    @Test
    void platformEncryptedColumnsExactOutputForEntities() {
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("totpSecret", EncryptType.AES, 32)),
                DynamicTableFacade.platformEncryptedColumns(null, SysUserEntity.class));
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("totpSecret", EncryptType.AES, 32)),
                DynamicTableFacade.platformEncryptedColumns(null, SysAdminEntity.class));
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("domainUserName", EncryptType.AES, 50),
                        new DynamicTableFacade.PlatformEncryptedColumn("domainUserPwd", EncryptType.AES, 50)),
                DynamicTableFacade.platformEncryptedColumns(null, SysCompEntity.class));
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("jdbcUrl", EncryptType.AES, 2000),
                        new DynamicTableFacade.PlatformEncryptedColumn("username", EncryptType.AES, 100),
                        new DynamicTableFacade.PlatformEncryptedColumn("password", EncryptType.AES, 100)),
                DynamicTableFacade.platformEncryptedColumns(null, SysDynamicDataSourceEntity.class));
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("apiKey", EncryptType.AES, 500)),
                DynamicTableFacade.platformEncryptedColumns(null, SysAiModelEntity.class));
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("script", EncryptType.AES, null),
                        new DynamicTableFacade.PlatformEncryptedColumn("draftDefinition", EncryptType.AES, null),
                        new DynamicTableFacade.PlatformEncryptedColumn("flowDefinition", EncryptType.AES, null)),
                DynamicTableFacade.platformEncryptedColumns(null, SysDyApiEntity.class));
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("definition", EncryptType.AES, null)),
                DynamicTableFacade.platformEncryptedColumns(null, SysDynamicApiVersionEntity.class));
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("flowDefinition", EncryptType.AES, null)),
                DynamicTableFacade.platformEncryptedColumns(null, SysTaskEntity.class));
    }

    /**
     * 平台加密列解析的策略判定：TOKEN 策略同入选（白名单口径为「加密列 + 其实体策略」而非仅 AES），
     * 未知策略与无注解字段不入选
     */
    @Test
    void platformEncryptedColumnsFollowFieldStrategies() {
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("aesField", EncryptType.AES, null),
                        new DynamicTableFacade.PlatformEncryptedColumn("tokenField", EncryptType.TOKEN, null)),
                DynamicTableFacade.platformEncryptedColumns(null, EncryptedColumnAmplifyTest.class));
    }

    /**
     * 平台加密列解析的列名与明文长口径：@TableColumn.name 优先、@Column.value 次之、末位字段名；
     * 列名小写归一后去重（保留首个）；明文长 @TableColumn.length 优先、@Column.length 回落、均未声明为 null
     */
    @Test
    void platformEncryptedColumnsResolveNamesWithCaseInsensitiveDedupe() {
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("explicit_col", EncryptType.AES, null),
                        new DynamicTableFacade.PlatformEncryptedColumn("eq_col", EncryptType.AES, null),
                        new DynamicTableFacade.PlatformEncryptedColumn("Secret", EncryptType.AES, null),
                        new DynamicTableFacade.PlatformEncryptedColumn("eq_len_col", EncryptType.AES, 64)),
                DynamicTableFacade.platformEncryptedColumns(null, NamingEntity.class));
    }

    /**
     * 平台加密列解析的子类覆盖口径：同名字段以子类声明为准（子类无 @Encryption → 不入清单；子类改标 TOKEN → 按 TOKEN 输出）
     */
    @Test
    void platformEncryptedColumnsRespectChildClassOverride() {
        assertTrue(DynamicTableFacade.platformEncryptedColumns(null, PlainChild.class).isEmpty());
        assertEquals(List.of(new DynamicTableFacade.PlatformEncryptedColumn("secret", EncryptType.TOKEN, null)),
                DynamicTableFacade.platformEncryptedColumns(null, TokenChild.class));
    }

    /**
     * 非加密列与无长度语义列不放大：非加密 STRING 列保持声明长度，加密 LONG_TEXT 列无长度
     *
     * @throws Exception 反射调用 entityColumns 失败
     */
    @Test
    void plainColumnsKeepDeclaredLength() throws Exception {
        assertEquals(50, columnLengthOf(SysCompEntity.class, "domainServer"));
        assertEquals(10, columnLengthOf(SysAdminEntity.class, "salt"));
        assertNull(columnLengthOf(SysDyApiEntity.class, "script"));
    }

    /**
     * 全实体不变量：每个「@Encryption + kind=STRING + 声明长度」字段（写死物理类型的列除外）的
     * 列长恒等于按加密策略换算的放大值——防未来再手写「密文容量」进注解
     *
     * @throws Exception 扫描/反射失败
     */
    @Test
    void everyEncryptedStringFieldAmplifiesDeterministically() throws Exception {
        var violations = new ArrayList<String>();
        for (var entityType : scanDomainEntities()) {
            var columns = entityColumns(entityType);
            var byName = new LinkedHashMap<String, DynamicColumn>();
            for (var column : columns) {
                byName.putIfAbsent(column.getName(), column);
            }
            for (var field : persistentFields(entityType)) {
                var ann = field.getAnnotation(TableColumn.class);
                var encryption = field.getAnnotation(Encryption.class);
                if (ann == null || encryption == null || ann.kind() != DynamicColumnKind.STRING) {
                    continue;
                }
                var eqColumn = field.getAnnotation(Column.class);
                var declared = ann.length() >= 0 ? ann.length() : eqColumn != null ? eqColumn.length() : -1;
                if (declared < 0) {
                    continue;
                }
                //写死物理类型的列 kind=AUTO 不参与放大（与 toColumn 判定对齐）
                if (StringUtils.isNotEmpty(ann.dbType()) || eqColumn != null && StringUtils.isNotEmpty(eqColumn.dbType())) {
                    continue;
                }
                var expected = FieldEncryptor.columnLength(declared, DynamicTableFacade.encryptTypeOf(encryption));
                var columnName = eqColumn != null && StringUtils.isNotEmpty(eqColumn.value()) ? eqColumn.value() : field.getName();
                var column = byName.get(columnName);
                if (column == null || column.getLength() == null || column.getLength() != expected) {
                    violations.add(entityType.getSimpleName() + "." + field.getName() + " 期望物理列长 " + expected
                            + "（明文 " + declared + "），实际 " + (column == null ? "无此列" : column.getLength()));
                }
            }
        }
        assertTrue(violations.isEmpty(), "加密列未按明文长度确定性放大:\n" + String.join("\n", violations));
    }

    /**
     * 方言降级口径：放大后超过当前方言 varchar 上限时降级长文本（H2 上限 2048 的 2048/2049 边界同样钉住）
     *
     * @param dialect  方言
     * @param length   声明（放大后）长度
     * @param expected 期望物理类型
     */
    @ParameterizedTest
    @CsvSource({
            "MYSQL, 10704, varchar(10704)",
            "DB2, 10704, varchar(10704)",
            "TDENGINE, 10704, varchar(10704)",
            "H2, 10704, clob",
            "ORACLE, 10704, clob",
            "SQLSERVER, 10704, nvarchar(max)",
            "DAMENG, 10704, text",
            "MYSQL, 2704, varchar(2704)",
            "ORACLE, 2704, nvarchar2(2704)",
            "SQLSERVER, 2704, nvarchar(2704)",
            "H2, 2704, clob",
            "MYSQL, 304, varchar(304)",
            "ORACLE, 304, nvarchar2(304)",
            "H2, 304, varchar(304)",
            "H2, 2048, varchar(2048)",
            "H2, 2049, clob",
            "MYSQL, 208, varchar(208)",
            "ORACLE, 208, nvarchar2(208)",
            "SQLSERVER, 208, nvarchar(208)",
            "DAMENG, 208, varchar(208)"
    })
    void columnTypeFallsBackToLongTextBeyondDialectLimit(DynamicDatabase dialect, int length, String expected) {
        var column = DynamicColumn.of("c", DynamicColumnKind.STRING).length(length);
        assertEquals(expected, dialect.columnType(column));
    }

    /**
     * 读取测试类用例字段的 @Encryption 注解
     *
     * @param fieldName 字段名
     * @return 注解，无注解字段返回 null
     * @throws NoSuchFieldException 字段缺失
     */
    private static Encryption annotation(String fieldName) throws NoSuchFieldException {
        return EncryptedColumnAmplifyTest.class.getDeclaredField(fieldName).getAnnotation(Encryption.class);
    }

    /**
     * 反射调用 entityColumns 取实体字段对应的放大后列长
     *
     * @param entityType 实体类
     * @param fieldName  字段名
     * @return 列长度；无长度语义的列返回 null
     * @throws Exception 字段缺失或反射失败
     */
    private static Integer columnLengthOf(Class<?> entityType, String fieldName) throws Exception {
        var field = fieldOf(entityType, fieldName);
        var eqColumn = field.getAnnotation(Column.class);
        var columnName = eqColumn != null && StringUtils.isNotEmpty(eqColumn.value()) ? eqColumn.value() : fieldName;
        for (var column : entityColumns(entityType)) {
            if (column.getName().equalsIgnoreCase(columnName)) {
                return column.getLength();
            }
        }
        throw new AssertionError("实体[" + entityType.getSimpleName() + "]未找到字段[" + fieldName + "]对应的列");
    }

    /**
     * 反射调用私有方法 {@code entityColumns(NameConversion, Class)}（列名按字段名解析，与 NameConversion=null 口径一致）
     *
     * @param entityType 实体类
     * @return 列定义全集
     * @throws Exception 反射失败
     */
    @SuppressWarnings("unchecked")
    private static List<DynamicColumn> entityColumns(Class<?> entityType) throws Exception {
        var method = DynamicTableFacade.class.getDeclaredMethod("entityColumns", NameConversion.class, Class.class);
        method.setAccessible(true);
        return (List<DynamicColumn>) method.invoke(null, null, entityType);
    }

    /**
     * 沿继承链查找字段
     *
     * @param entityType 实体类
     * @param fieldName  字段名
     * @return 字段
     * @throws NoSuchFieldException 整条继承链均无该字段
     */
    private static Field fieldOf(Class<?> entityType, String fieldName) throws NoSuchFieldException {
        for (var current = entityType; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                //继续沿父类链查找
            }
        }
        throw new NoSuchFieldException(entityType.getSimpleName() + "." + fieldName);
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
        var domainUrl = EncryptedColumnAmplifyTest.class.getClassLoader().getResource("com/openloom/core/domain");
        assertTrue(domainUrl != null, "未找到编译输出包目录 com/openloom/core/domain，请先编译 core-model");
        Path domainDir = Paths.get(domainUrl.toURI());
        var entities = new ArrayList<Class<?>>();
        try (Stream<Path> stream = Files.walk(domainDir)) {
            var classNames = stream
                    .filter(path -> path.toString().endsWith(".class"))
                    .filter(path -> !path.getFileName().toString().contains("$"))
                    .map(path -> toClassName(domainDir, path))
                    .toList();
            for (var name : classNames) {
                var clazz = Class.forName(name, false, EncryptedColumnAmplifyTest.class.getClassLoader());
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
        var relative = domainDir.relativize(path).toString();
        return ("com.openloom.core.domain." + relative.substring(0, relative.length() - ".class".length()))
                .replace('\\', '.').replace('/', '.');
    }

    /**
     * 收集实体继承链上的持久化字段（跳过 static/合成字段；子类同名字段覆盖父类，与 entityColumns 口径一致）
     *
     * @param clazz 实体类
     * @return 字段列表
     */
    private static List<Field> persistentFields(Class<?> clazz) {
        var seen = new HashSet<String>();
        var result = new ArrayList<Field>();
        for (var current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
            for (var field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                if (seen.add(field.getName())) {
                    result.add(field);
                }
            }
        }
        return result;
    }
}
