package com.openloom.core.kernel.dynamicTable;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * 索引键长度规则：按方言能力判定列/索引能否建索引，纯函数不访问数据库
 * <p>
 * 判定分三态，对应前端三种展示：
 * <ul>
 *   <li>{@code indexable=false} + {@code reason}：确定建不成，配置期与同步期都拦截</li>
 *   <li>{@code indexable=true} + {@code warning}：按保守估算超限，但方言的上限数值无法连库确认，只提示不拦</li>
 *   <li>{@code indexable=true} 且两者皆空：正常</li>
 * </ul>
 * 两者互斥：{@code reason} 非空时 {@code warning} 必为空，反之亦然。
 * <p>
 * 方言可为 null（数据源类型无法识别时 {@link DynamicDatabase#from} 会抛异常），此时回落 {@link #legacy(DynamicColumn)}，
 * 保证识别失败不会让结论比历史行为更宽松或更严格。
 */
public class IndexKeyRules {

    /**
     * 无方言信息时的单列长度上限（字符）：按 MySQL InnoDB utf8mb4 的 3072 字节 / 4 推得，与引入方言能力前的固定规则一致
     */
    private static final int LEGACY_MAX_COLUMN_LENGTH = 768;
    /**
     * STRING 列未显式指定长度时的默认长度，与 {@link DynamicDatabase#columnType(DynamicColumn)} 的取值一致
     */
    private static final int DEFAULT_STRING_LENGTH = 255;

    private IndexKeyRules() {
    }

    /**
     * 索引可行性判定结论
     *
     * @param indexable 是否允许建索引
     * @param reason    不允许的原因；允许时为 null
     * @param warning   允许但按保守估算超限的提示；无提示时为 null
     * @param keyBytes  索引键字节数估算；无法估算（大对象列、方言未知）时为 0
     */
    public record IndexVerdict(boolean indexable, @Nullable String reason, @Nullable String warning, int keyBytes) {
    }

    /**
     * 单列索引可行性判定
     *
     * @param dialect 目标方言，可为 null（回落 {@link #legacy(DynamicColumn)}）
     * @param column  列定义
     * @return 判定结论
     */
    public static IndexVerdict ofColumn(@Nullable DynamicDatabase dialect, DynamicColumn column) {
        if (dialect == null) {
            return legacy(column);
        }
        var capability = dialect.indexCapability();
        if (!capability.indexSupported()) {
            return new IndexVerdict(false, "数据库[" + dialect.displayName() + "]不支持通用二级索引语法", null, 0);
        }
        if (dialect.isLobColumn(column)) {
            return new IndexVerdict(false, "长文本列建索引需指定前缀长度，暂不支持", null, 0);
        }
        return verdictByBytes(dialect, capability, keyBytes(dialect, column), "索引键约");
    }

    /**
     * 组合索引可行性判定：各方言的上限针对整个索引键而非单列，故需要逐列估算后求和
     * <p>逐列的超限提示不在此汇总（前端按列各自展示），本方法只报单列被拒与总键长超限两类结论
     *
     * @param dialect 目标方言，可为 null（逐列回落 {@link #legacy(DynamicColumn)}，不做总长判定）
     * @param columns 索引列清单（按索引内顺序）
     * @return 判定结论；keyBytes 为各列估算之和
     */
    public static IndexVerdict ofIndex(@Nullable DynamicDatabase dialect, List<DynamicColumn> columns) {
        if (dialect == null) {
            for (var column : columns) {
                var verdict = legacy(column);
                if (!verdict.indexable()) {
                    return verdict;
                }
            }
            return ofKeyBytes(null, 0);
        }
        var total = 0;
        for (var column : columns) {
            var verdict = ofColumn(dialect, column);
            if (!verdict.indexable()) {
                //单列已被拒时交回该列的原因，比「总键长超限」更具体
                return verdict;
            }
            total += verdict.keyBytes();
        }
        return ofKeyBytes(dialect, total);
    }

    /**
     * 合计键长判定：各方言的键长上限针对整个索引而非单列，逐列通过不代表合计通过
     * <p>与 {@link #ofIndex} 共用同一阈值逻辑，供只拿得到各列字节数估算（如配置期从物理列 DTO 求和）的调用方使用，
     * 避免配置期与同步期各写一套判定后出现「配置存得下但同步必然失败」</p>
     *
     * @param dialect       目标方言，可为 null（不做长度判定，与 {@link #legacy} 一致）
     * @param totalKeyBytes 索引键字节数合计
     * @return 判定结论
     */
    public static IndexVerdict ofKeyBytes(@Nullable DynamicDatabase dialect, int totalKeyBytes) {
        if (dialect == null) {
            return new IndexVerdict(true, null, null, 0);
        }
        var capability = dialect.indexCapability();
        if (!capability.indexSupported()) {
            return new IndexVerdict(false, "数据库[" + dialect.displayName() + "]不支持通用二级索引语法", null, 0);
        }
        return verdictByBytes(dialect, capability, totalKeyBytes, "索引键合计约");
    }

    /**
     * 无方言信息时的兜底判定，逐字保留引入方言能力前的规则与文案
     *
     * @param column 列定义
     * @return 判定结论
     */
    public static IndexVerdict legacy(DynamicColumn column) {
        if (column.getKind() == DynamicColumnKind.LONG_TEXT) {
            return new IndexVerdict(false, "长文本列建索引需指定前缀长度，暂不支持", null, 0);
        }
        if (column.getKind() == DynamicColumnKind.STRING && column.getLength() != null
                && column.getLength() > LEGACY_MAX_COLUMN_LENGTH) {
            return new IndexVerdict(false,
                    "长度" + column.getLength() + "超出单列索引长度上限" + LEGACY_MAX_COLUMN_LENGTH + "个字符", null, 0);
        }
        return new IndexVerdict(true, null, null, 0);
    }

    /**
     * 按字节数与方言上限出结论：确信建索引时必然报错的方言拦截，其余只警告
     *
     * @param dialect    方言
     * @param capability 方言能力
     * @param bytes      索引键字节数估算
     * @param prefix     文案前缀（区分单列与合计）
     * @return 判定结论
     */
    private static IndexVerdict verdictByBytes(DynamicDatabase dialect, IndexCapability capability, int bytes, String prefix) {
        if (bytes <= capability.maxIndexKeyBytes()) {
            return new IndexVerdict(true, null, null, bytes);
        }
        var text = prefix + bytes + "字节，超出数据库[" + dialect.displayName() + "]单索引键上限"
                + capability.maxIndexKeyBytes() + "字节";
        if (capability.ddlTimeEnforced()) {
            return new IndexVerdict(false, text, null, bytes);
        }
        return new IndexVerdict(true, null, text + "（上限值取自厂商文档且随版本/页大小变化，按保守估算，实际以数据库为准）", bytes);
    }

    /**
     * 列在索引键中占用的字节数估算（保守取该方言常用宽字符集的最大字节数，不查库中实际字符集）
     * <p>AUTO（dbType 写死物理类型）与 LONG_TEXT 无法估算返回 0：LONG_TEXT 已在 {@code isLobColumn} 拦下不会走到这里，
     * AUTO 沿用引入本规则前的放行行为
     *
     * @param dialect 方言
     * @param column  列定义
     * @return 字节数估算
     */
    private static int keyBytes(DynamicDatabase dialect, DynamicColumn column) {
        return switch (column.getKind()) {
            case ID -> 8;
            case INT -> 4;
            case BOOLEAN -> 1;
            case DATE -> 3;
            case TIME -> 3;
            case DATETIME -> 8;
            //每 9 位十进制数占 4 字节的近似取整，精度上限 38 时约 20 字节，远小于各方言的索引键上限
            case DECIMAL -> (column.getLength() == null ? 18 : column.getLength()) / 2 + 1;
            case STRING -> {
                var length = column.getLength() == null ? DEFAULT_STRING_LENGTH : column.getLength();
                yield length * dialect.indexCapability().bytesPerChar();
            }
            case LONG_TEXT, AUTO -> 0;
        };
    }
}
