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

import static com.openloom.core.service.impl.schema.DynamicTableSupport.*;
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
class DynamicTableDiagnostics {

    /**
     * 索引比对（默认数据源；只比对不变更，把待执行 SQL 与结论交回调用方）
     * 与 {@link #syncIndexes(Class)} 的差别：后者面向实体注解、结果只写日志；本方法面向运行时配置（如数据模型的索引定义），
     * 结果需要呈现给管理员评估后手工执行，因此以返回值而非日志输出
     *
     * @param table   物理表名
     * @param indexes 期望的索引定义全集
     * @return 比对结果；表不存在时为空结果
     */
    public static IndexDiff diffIndexes(@NonNull String table, @NonNull List<DynamicIndex> indexes) {
        var db = DbUtils.getEasyEntityQuery();
        return doDiffIndexes(db, resolveDialect(db), table, indexes);
    }

    /**
     * 索引结构检查（默认数据源，只读）：给出逐索引的缺失/定义不一致/库中多出/未核对明细，供差异展示使用
     * <p>与 {@link #diffIndexes} 同源：{@code diffIndexes} 由本方法结果聚合而成，
     * 保证「差异清单展示」与「同步结果」不会出现两套口径</p>
     *
     * @param table   物理表名
     * @param indexes 期望的索引定义全集
     * @return 索引结构检查结果；表不存在时 {@code tableExists=false}
     */
    public static IndexInspection inspectIndexes(@NonNull String table, @NonNull List<DynamicIndex> indexes) {
        var db = DbUtils.getEasyEntityQuery();
        return doInspectIndexes(db, resolveDialect(db), table, indexes);
    }

    /**
     * 列类型比对（默认数据源；只比对不变更，把待执行改型 SQL 与结论交回调用方）
     * 与 {@link #diffIndexes} 同一设计：面向运行时配置（如数据模型的字段定义），
     * 结果呈现给管理员评估后手工执行（改型在大表上可能长时间锁表，且有的类型转换会丢数据）
     *
     * @param table   物理表名
     * @param columns 期望的列定义全集
     * @return 比对结果；表不存在时为空结果
     */
    public static ColumnDiff diffColumns(@NonNull String table, @NonNull List<DynamicColumn> columns) {
        var db = DbUtils.getEasyEntityQuery();
        return doDiffColumns(db, resolveDialect(db), table, columns);
    }

    /**
     * 列结构检查（默认数据源，只读）：在列类型比对的基础上补齐「缺列」与孤儿列，供差异展示使用
     * <p>与 {@link #diffColumns} 同源：{@code diffColumns} 由本方法结果聚合而成，
     * 保证「差异清单展示」与「同步结果/红点判定」不会出现两套口径</p>
     *
     * @param table   物理表名
     * @param columns 期望的列定义全集
     * @return 列结构检查结果；表不存在时 {@code tableExists=false}
     */
    public static ColumnInspection inspectColumns(@NonNull String table, @NonNull List<DynamicColumn> columns) {
        var db = DbUtils.getEasyEntityQuery();
        return doInspectColumns(db, resolveDialect(db), table, columns);
    }

    /**
     * 列扩容同步（默认数据源）：把「声明容量大于物理容量」的字符串列改型直接执行——容量扩大可证明无损（不会截断数据），
     * 其余列类型差异（缩减、类型变更、无法比对）不执行，与 {@link #diffColumns} 同口径只比对交管理员人工处理
     * <p>表不存在或列元数据读取失败时不执行任何变更返回空结果：读不到现状就无法证明改动无损，降级提示由 {@link #diffColumns} 给出。
     * 单列执行失败（如 SQL Server 带默认约束列不能直接改型）只降级该列：SQL 仍由后续 diffColumns 输出到待执行清单，此处补原因说明</p>
     *
     * @param table   物理表名
     * @param columns 期望的列定义全集
     * @return 扩容结果；表不存在或元数据不可读时为空结果
     */
    public static ColumnExpansion expandColumns(@NonNull String table, @NonNull List<DynamicColumn> columns) {
        var db = DbUtils.getEasyEntityQuery();
        return doExpandColumns(db, resolveDialect(db), table, columns);
    }

    /**
     * 必填列 NOT NULL 收紧（默认数据源）：模型声明 required 的列在数据库中可空时直接收紧
     * <p>收紧前先探测是否存在空值：存在 NULL 说明存量数据不满足约束，跳过该列并提示（不阻断其余列、不整单失败）；
     * 方言不支持在线加约束时只提示人工迁移；单列执行失败只降级该列</p>
     *
     * @param table   物理表名
     * @param columns 期望的列定义全集
     * @return 收紧结果；表不存在或列元数据不可读时为空结果
     */
    public static ColumnNotNullEnforcement enforceNotNull(@NonNull String table, @NonNull List<DynamicColumn> columns) {
        var db = DbUtils.getEasyEntityQuery();
        return doEnforceNotNull(db, resolveDialect(db), table, columns);
    }
}
