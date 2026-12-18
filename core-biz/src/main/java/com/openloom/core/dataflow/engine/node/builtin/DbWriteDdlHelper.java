package com.openloom.core.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.node.builtin.TableRefs;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.utils.DbUtils;

import java.util.Locale;

/**
 * 数据库输出自动建表/补列的公共口径：列类型映射、列定义构建与平台业务表写保护。
 * <p>运行期建表（core 模块数据库输出节点）与配置期「更新目标表」端点共用，避免类型兜底与安全线两套实现漂移。</p>
 *
 * @since 0.0.1
 */
public final class DbWriteDdlHelper {
    /**
     * 平台业务数据模型元数据表（禁止写入）
     */
    private static final String BIZ_DATA_MODEL_TABLE = "sys_biz_data_model";

    private DbWriteDdlHelper() {
    }

    /**
     * 解析列类型文本（空与 AUTO 兜底字符串；未知类型报错）
     *
     * @param text 类型文本（DynamicColumnKind 名称）
     * @return 语义类型
     * @throws BusinessException 类型不受支持时抛出
     */
    public static DynamicColumnKind kindOf(String text) {
        if (text == null || text.isBlank() || DynamicColumnKind.AUTO.name().equalsIgnoreCase(text.trim())) {
            return DynamicColumnKind.STRING;
        }
        try {
            return DynamicColumnKind.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException("不支持的列类型: " + text);
        }
    }

    /**
     * 构建动态列（标识符校验 + 可选长度/精度/非空/注释）
     *
     * @param name    列名
     * @param kind    语义类型（空或 AUTO 兜底字符串）
     * @param notNull 是否非空
     * @param length  长度或精度，可空
     * @param scale   小数位，可空
     * @param comment 列注释，可空
     * @return 列定义
     */
    public static DynamicColumn column(String name, String kind, Boolean notNull,
                                       Integer length, Integer scale, String comment) {
        return column(name, kindOf(kind), notNull, length, scale, comment);
    }

    /**
     * 构建动态列（语义类型已解析）
     *
     * @param name    列名
     * @param kind    语义类型（空或 AUTO 兜底字符串）
     * @param notNull 是否非空
     * @param length  长度或精度，可空
     * @param scale   小数位，可空
     * @param comment 列注释，可空
     * @return 列定义
     */
    public static DynamicColumn column(String name, DynamicColumnKind kind, Boolean notNull,
                                       Integer length, Integer scale, String comment) {
        AssertUtils.isTrue(TableRefs.validIdentifier(name), "列名不合法: " + name);
        DynamicColumn column = DynamicColumn.of(name,
                kind == null || kind == DynamicColumnKind.AUTO ? DynamicColumnKind.STRING : kind);
        if (length != null && length > 0) {
            column.length(length);
        }
        if (scale != null && scale >= 0) {
            column.scale(scale);
        }
        if (Boolean.TRUE.equals(notNull)) {
            column.notNull();
        }
        if (comment != null && !comment.isBlank()) {
            column.comment(comment.trim());
        }
        return column;
    }

    /**
     * 平台业务数据写保护：目标表命中数据模型元数据表或任一业务数据模型物理表时拒绝
     *
     * @param table 目标表
     */
    public static void assertNotPlatformBizWrite(String table) {
        AssertUtils.isFalse(BIZ_DATA_MODEL_TABLE.equalsIgnoreCase(table),
                "数据处理流不允许写入数据模型元数据表[" + table + "]");
        var exists = DbUtils.getEasyEntityQuery().queryable(SysBizDataModelEntity.class)
                .where(model -> model.code().toUpper().eq(table.toUpperCase(Locale.ROOT)))
                .any();
        AssertUtils.isFalse(exists, "数据处理流不允许写入业务数据模型表[" + table + "]，业务数据写入请走工作流");
    }
}
