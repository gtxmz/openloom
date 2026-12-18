package com.openloom.core.service.impl.schema;

import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.bizData.FieldEncryptor;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.Encryption;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.configuration.nameconversion.NameConversion;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.domain.dyapi.DyApiTableMeta;
import com.openloom.core.kernel.dynamicTable.*;
import com.openloom.core.strategy.AESEncryptionStrategy;
import com.openloom.core.strategy.FieldTokenEncryptionStrategy;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import javax.sql.DataSource;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.DynamicIndex;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.kernel.dynamicTable.TableColumn;

import static com.openloom.core.service.impl.schema.DynamicTablePhysical.*;
import static com.openloom.core.service.impl.schema.DynamicTableIntrospect.*;
import static com.openloom.core.service.impl.schema.DynamicTableTypeSupport.*;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexDiff;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexInspection;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexIssue;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnDiff;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnInspection;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnIssue;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnNotNullEnforcement;
import com.openloom.core.service.impl.schema.DynamicTableFacade.EntityDiffItem;
import com.openloom.core.service.impl.schema.DynamicTableFacade.EntityDiff;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnExpansion;
import com.openloom.core.service.impl.schema.DynamicTableFacade.TableSpec;
import com.openloom.core.service.impl.schema.DynamicTableFacade.TableColumnSpec;
import com.openloom.core.service.impl.schema.DynamicTableFacade.TableIndexSpec;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PlatformEncryptedColumn;
import com.openloom.core.service.impl.schema.DynamicTableFacade.CreatePlan;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexPlan;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PrimaryKeyInfo;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ActualIndex;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PhysicalColumn;
import com.openloom.core.service.impl.schema.DynamicTableFacade.TypeProblem;

@XSlf4j
class DynamicTableSupport {

    /**
     * 计算列定义全集中物理表缺失的列（补列与状态检查共用同一比对结果，防止两口径漂移）
     *
     * @param existingColumns 物理表已有列名（来自数据库目录，大小写随库）
     * @param columns         列定义全集
     * @return 缺失的列定义，按全集声明顺序排列；无缺失时为空列表
     */
    static List<DynamicColumn> missingOf(Set<String> existingColumns, List<DynamicColumn> columns) {
        var missing = new ArrayList<DynamicColumn>();
        for (var col : columns) {
            var has = existingColumns.stream().anyMatch(e -> e.equalsIgnoreCase(col.getName()));
            if (!has) {
                missing.add(col);
            }
        }
        return missing;
    }

    /**
     * 由 EasyEntityQuery 运行时解析其数据源的数据库方言
     *
     * @param db 数据源对应的 EasyEntityQuery
     * @return 解析到的方言
     */
    static DynamicDatabase resolveDialect(EasyEntityQuery db) {
        return DynamicDatabase.from(DbUtils.getDbType(db));
    }

    /**
     * 解析目标数据源的 EasyEntityQuery
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @return 数据源对应的 EasyEntityQuery
     * @throws ArgumentException 默认数据源不可用或指定名称的数据源不存在/未启用时抛出
     */
    static EasyEntityQuery resolveEasyEntityQuery(@Nullable String dsName) {
        if (StringUtils.isEmpty(dsName)) {
            return DbUtils.getEasyEntityQuery();
        }
        var db = DbUtils.getEasyEntityQuery(dsName);
        AssertUtils.notNull(db, "数据源[" + dsName + "]不存在或未启用");
        return db;
    }

    /**
     * 解析目标数据源的连接对象
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @return 数据源连接对象
     * @throws ArgumentException 数据源不可用时抛出
     */
    static DataSource resolveDataSource(@Nullable String dsName) {
        var db = resolveEasyEntityQuery(dsName);
        var dataSource = db.getRuntimeContext().getEasyQueryDataSource().getDefaultDataSource();
        if (dataSource == null) {
            throw new ArgumentException(StringUtils.isEmpty(dsName) ? "默认数据源不可用" : "数据源[" + dsName + "]不可用");
        }
        return dataSource;
    }

    /**
     * 由数据源名称解析其数据库方言
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @return 解析到的方言
     */
    static DynamicDatabase resolveDialect(@Nullable String dsName) {
        return resolveDialect(resolveEasyEntityQuery(dsName));
    }

    /**
     * 由 EasyEntityQuery 运行时获取其数据源 easy-query 配置的命名转换实现
     *
     * @param db 数据源对应的 EasyEntityQuery
     * @return 当前生效的 NameConversion 实现类；未配置时为 null，列名将与实体字段名一致
     */
    static NameConversion resolveNameConversion(EasyEntityQuery db) {
        return db.getRuntimeContext().getService(NameConversion.class);
    }

    /**
     * 解析实体（含父类链）上的 easy-query @Table 注解
     *
     * @param entityType 实体类
     * @return 首个找到的 @Table 注解
     * @throws ArgumentException 实体未标注 @Table 时抛出
     */
    static Table resolveTable(@NonNull Class<?> entityType) {
        for (var c = entityType; c != null && c != Object.class; c = c.getSuperclass()) {
            var table = c.getAnnotation(Table.class);
            if (table != null) {
                return table;
            }
        }
        throw new ArgumentException("实体[" + entityType.getName() + "]未标注 @Table，无法确定物理表名");
    }

    /**
     * 解析实体对应的物理表名
     *
     * @param entityType 实体类
     * @return @Table 注解的表名
     * @throws ArgumentException 未标注 @Table 或表名为空时抛出
     */
    static String resolveTableName(Class<?> entityType) {
        var table = resolveTable(entityType);
        if (StringUtils.isEmpty(table.value())) {
            throw new ArgumentException("实体[" + entityType.getName() + "]的 @Table 表名为空");
        }
        return table.value();
    }

    /**
     * 解析实体为建表列定义清单：仅读取标注 {@link TableColumn} 的字段，无注解字段不参与建表
     * 沿父类链扫描（跳过 static/synthetic 字段），子类同名字段覆盖父类；输出父类字段在前，各类内保持字段声明顺序（DDL 列顺序与继承结构一致）
     *
     * @param nameConversion 数据源 easy-query 配置的命名转换实现，可为 null（null 时默认列名与字段名一致）
     * @param entityType     实体类
     * @return 列定义全集
     * @throws ArgumentException 注解未指定列类型（kind/dbType 二选一）时抛出
     */
    static List<DynamicColumn> entityColumns(NameConversion nameConversion, Class<?> entityType) {
        var classes = new ArrayList<Class<?>>();
        for (var c = entityType; c != null && c != Object.class; c = c.getSuperclass()) {
            classes.add(c);
        }
        var fieldByName = new LinkedHashMap<String, Field>();
        var fieldsByClass = new LinkedHashMap<Class<?>, List<Field>>();
        for (var c : classes) {
            var classFields = new ArrayList<Field>();
            for (var f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) {
                    continue;
                }
                classFields.add(f);
                fieldByName.putIfAbsent(f.getName(), f);
            }
            fieldsByClass.put(c, classFields);
        }
        var columns = new ArrayList<DynamicColumn>();
        for (var classFields : fieldsByClass.reversed().values()) {
            for (var field : classFields) {
                if (fieldByName.get(field.getName()) != field) {
                    continue;
                }
                var ann = field.getAnnotation(TableColumn.class);
                if (ann != null) {
                    columns.add(toColumn(field, ann, field.getAnnotation(Column.class), nameConversion));
                }
            }
        }
        return columns;
    }

    /**
     * 字段 + 注解 → 列定义（列名优先级：注解 name > easy-query @Column value > 按数据源 NameConversion 转换的字段名，未配置时与字段名一致）
     * 注解未指定的属性（dbType/length/scale/notNull/primaryKey/comment/defaultValue）回落取 easy-query @Column 的对应属性（defaultValue→dbDefault），仍无值时用内置默认
     * notNull/primaryKey 为三态：显式 TRUE/FALSE 直接生效（显式 FALSE 阻止回落），DEFAULT 才回落
     * 加密列（@Encryption 且 kind=STRING）的长度为明文口径：按加密策略自动放大为物理列长（{@link TableColumn#length()}）
     *
     * @param field          实体字段
     * @param ann            字段上的 @TableColumn 注解
     * @param eqColumn       字段上的 easy-query @Column 注解，可为 null
     * @param nameConversion 数据源 easy-query 配置的命名转换实现，可为 null
     * @return 列定义
     * @throws ArgumentException 注解 kind 与注解/@Column 的 dbType 均未指定时抛出
     */
    static DynamicColumn toColumn(Field field, TableColumn ann, Column eqColumn, NameConversion nameConversion) {
        var name = StringUtils.isNotEmpty(ann.name()) ? ann.name() : defaultColumnName(field, eqColumn, nameConversion);
        var dbType = StringUtils.isNotEmpty(ann.dbType()) ? ann.dbType() : eqColumn != null ? eqColumn.dbType() : "";
        DynamicColumn column;
        if (StringUtils.isNotEmpty(dbType)) {
            column = DynamicColumn.of(name, DynamicColumnKind.AUTO).dbType(dbType);
        } else if (ann.kind() != DynamicColumnKind.AUTO) {
            column = DynamicColumn.of(name, ann.kind());
        } else {
            throw new ArgumentException("字段[" + field.getName() + "]未指定列类型，kind/dbType 与 @Column.dbType 均为空");
        }
        var length = ann.length() >= 0 ? ann.length() : eqColumn != null ? eqColumn.length() : -1;
        if (length >= 0) {
            //加密列声明的是明文长度，物理列长按加密方式放大（写死物理类型的列 kind=AUTO 不参与）
            var encryptType = encryptTypeOf(field.getAnnotation(Encryption.class));
            if (encryptType.encrypted() && column.getKind() == DynamicColumnKind.STRING) {
                length = FieldEncryptor.columnLength(length, encryptType);
            }
            column.length(length);
        }
        // @Column 的 scale 默认 0 与显式 0 无法区分，仅取正值回落
        var scale = ann.scale() >= 0 ? ann.scale() : eqColumn != null && eqColumn.scale() > 0 ? eqColumn.scale() : -1;
        if (scale >= 0) {
            column.scale(scale);
        }
        if (ann.notNull() == BoolDefault.TRUE || ann.notNull() == BoolDefault.DEFAULT && eqColumn != null && !eqColumn.nullable()) {
            column.notNull();
        }
        if (ann.primaryKey() == BoolDefault.TRUE || ann.primaryKey() == BoolDefault.DEFAULT && eqColumn != null && eqColumn.primaryKey()) {
            column.primaryKey();
        }
        var comment = StringUtils.isNotEmpty(ann.comment()) ? ann.comment() : eqColumn != null ? eqColumn.comment() : "";
        if (StringUtils.isNotEmpty(comment)) {
            column.comment(comment);
        }
        var defaultValue = StringUtils.isNotEmpty(ann.defaultValue()) ? ann.defaultValue()
                : (eqColumn != null ? eqColumn.dbDefault() : "");
        if (StringUtils.isNotEmpty(defaultValue)) {
            column.defaultValue(defaultValue);
        }
        return column;
    }

    /**
     * 解析字段加密策略为加密方式（toColumn 长度放大专用映射；只读策略类不实例化）
     * 未知/自定义策略按不加密处理：放大公式以内置策略的密文膨胀上界为前提，未知策略无此保证，fail-safe 不放大
     *
     * @param encryption 字段上的 easy-query @Encryption 注解，可为 null
     * @return 加密方式；无注解或未知策略返回 {@link EncryptType#NONE}
     */
    static EncryptType encryptTypeOf(@Nullable Encryption encryption) {
        if (encryption == null) {
            return EncryptType.NONE;
        }
        var strategy = encryption.strategy();
        if (strategy == AESEncryptionStrategy.class) {
            return EncryptType.AES;
        }
        if (strategy == FieldTokenEncryptionStrategy.class) {
            return EncryptType.TOKEN;
        }
        return EncryptType.NONE;
    }

    /**
     * 解析字段的默认列名
     *
     * @param field          实体字段
     * @param eqColumn       字段上的 easy-query @Column 注解，可为 null
     * @param nameConversion 数据源 easy-query 配置的命名转换实现，可为 null
     * @return @Column 的 value（显式列名），为空则按 NameConversion 转换字段名（未配置时与字段名一致）
     */
    static String defaultColumnName(Field field, Column eqColumn, NameConversion nameConversion) {
        if (eqColumn != null && StringUtils.isNotEmpty(eqColumn.value())) {
            return eqColumn.value();
        }
        return nameConversion == null ? field.getName() : nameConversion.convert(field.getName());
    }

    /**
     * 解析实体（含父类链）上 easy-query {@link TableIndex} 注解为索引定义清单
     * 索引列优先按物理列名（忽略大小写）匹配列定义，否则按实体字段名解析列名；未声明索引名时按 "idx_表名_列1_列2" 生成
     *
     * @param table          物理表名
     * @param nameConversion 数据源 easy-query 配置的命名转换实现，可为 null
     * @param entityType     实体类
     * @param columns        实体列定义全集（索引列须从中解析）
     * @return 索引定义全集（索引名小写去重），未声明索引时为空列表
     * @throws ArgumentException 索引未声明列或引用了不存在的列时抛出
     */
    static List<DynamicIndex> entityIndexes(String table, NameConversion nameConversion, Class<?> entityType, List<DynamicColumn> columns) {
        var annotations = new ArrayList<TableIndex>();
        for (var c = entityType; c != null && c != Object.class; c = c.getSuperclass()) {
            annotations.addAll(Arrays.asList(c.getDeclaredAnnotationsByType(TableIndex.class)));
        }
        if (annotations.isEmpty()) {
            return List.of();
        }
        var fieldColumns = fieldColumns(nameConversion, entityType);
        var byName = new LinkedHashMap<String, DynamicIndex>();
        for (var ann : annotations) {
            if (ann.fields().length == 0) {
                throw new ArgumentException("实体[" + entityType.getName() + "]的 @TableIndex[" + ann.name() + "]未声明索引列");
            }
            if (ann.descendingFields().length > 0) {
                log.warn("实体[{}]的 @TableIndex[{}]声明了降序字段{}，暂不支持降序，按升序处理", entityType.getName(), ann.name(), Arrays.toString(ann.descendingFields()));
            }
            var indexColumns = new ArrayList<String>();
            for (var field : ann.fields()) {
                indexColumns.add(resolveIndexColumn(field, columns, fieldColumns, entityType, ann.name()));
            }
            var name = StringUtils.isNotEmpty(ann.name()) ? ann.name() : defaultIndexName(table, indexColumns);
            byName.putIfAbsent(name.toLowerCase(), DynamicIndex.of(name, ann.unique(), indexColumns, ann.comment()));
        }
        return List.copyOf(byName.values());
    }

    /**
     * 解析实体（含父类链）标注 {@link TableColumn} 的字段名 → 列名映射（子类同名字段优先）
     *
     * @param nameConversion 数据源 easy-query 配置的命名转换实现，可为 null
     * @param entityType     实体类
     * @return 字段名 → 列名映射，保持声明顺序
     */
    static Map<String, String> fieldColumns(NameConversion nameConversion, Class<?> entityType) {
        var fieldColumns = new LinkedHashMap<String, String>();
        for (var c = entityType; c != null && c != Object.class; c = c.getSuperclass()) {
            for (var f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) {
                    continue;
                }
                var ann = f.getAnnotation(TableColumn.class);
                if (ann != null) {
                    fieldColumns.putIfAbsent(f.getName(), toColumn(f, ann, f.getAnnotation(Column.class), nameConversion).getName());
                }
            }
        }
        return fieldColumns;
    }

    /**
     * 解析索引注解声明的单个索引列：优先按物理列名（忽略大小写）匹配列定义，否则按实体字段名解析列名
     *
     * @param field        索引注解 fields 中的列声明（物理列名或实体字段名）
     * @param columns      实体列定义全集
     * @param fieldColumns 实体字段名 → 列名映射
     * @param entityType   实体类（异常信息用）
     * @param indexName    索引名（异常信息用）
     * @return 解析到的物理列名
     * @throws ArgumentException 列声明无法匹配任何列定义时抛出
     */
    static String resolveIndexColumn(String field, List<DynamicColumn> columns, Map<String, String> fieldColumns, Class<?> entityType, String indexName) {
        for (var col : columns) {
            if (col.getName().equalsIgnoreCase(field)) {
                return col.getName();
            }
        }
        var resolved = fieldColumns.get(field);
        if (resolved != null) {
            return resolved;
        }
        throw new ArgumentException("实体[" + entityType.getName() + "]的 @TableIndex[" + indexName + "]引用了不存在的列[" + field + "]");
    }

    /**
     * 生成默认索引名：idx_表名_列1_列2（小写）
     *
     * @param table        物理表名
     * @param indexColumns 索引列名清单
     * @return 默认索引名
     */
    static String defaultIndexName(String table, List<String> indexColumns) {
        return ("idx_" + table + "_" + String.join("_", indexColumns)).toLowerCase();
    }
}
