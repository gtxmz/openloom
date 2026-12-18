package com.openloom.core.domain.bizQuery;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_FULL;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_LAZY;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_PAGED;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.OPTION_FORMAT_FLAT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.OPTION_FORMAT_TREE;

/**
 * 选择器选项形状：数据格式（FLAT/TREE）与加载方式（PAGED/FULL/LAZY）的归一与组合判定。
 * <p>空值统一按 FLAT + PAGED 解释，存量方案行为不变；保存校验与运行期取数共用同一套判定，
 * 避免两处各写一遍组合规则后漂移。</p>
 */
public final class BizQueryOptionShape {
    private BizQueryOptionShape() {
    }

    /**
     * 归一化选项数据格式
     *
     * @param raw 方案存储值，可为空
     * @return FLAT 或 TREE（空值与未知值均按 FLAT）
     */
    public static String formatOf(String raw) {
        return OPTION_FORMAT_TREE.equals(raw) ? OPTION_FORMAT_TREE : OPTION_FORMAT_FLAT;
    }

    /**
     * 归一化选项加载方式
     *
     * @param raw 方案存储值，可为空
     * @return PAGED、FULL 或 LAZY（空值与未知值均按 PAGED）
     */
    public static String loadModeOf(String raw) {
        if (LOAD_MODE_FULL.equals(raw)) {
            return LOAD_MODE_FULL;
        }
        if (LOAD_MODE_LAZY.equals(raw)) {
            return LOAD_MODE_LAZY;
        }
        return LOAD_MODE_PAGED;
    }

    /**
     * 格式与加载方式的组合是否合法
     * <p>平面只支持关键字分页或一次全量；层级只支持一次全量或逐级——层级数据没有明确的“按页切树”语义。</p>
     *
     * @param format   选项数据格式
     * @param loadMode 选项加载方式
     * @return true 表示组合合法
     */
    public static boolean isValid(String format, String loadMode) {
        if (OPTION_FORMAT_FLAT.equals(format)) {
            return LOAD_MODE_PAGED.equals(loadMode) || LOAD_MODE_FULL.equals(loadMode);
        }
        if (OPTION_FORMAT_TREE.equals(format)) {
            return LOAD_MODE_FULL.equals(loadMode) || LOAD_MODE_LAZY.equals(loadMode);
        }
        return false;
    }

    /**
     * 该加载方式是否强制要求声明关键字搜索能力（只有关键字分页必需）
     *
     * @param loadMode 选项加载方式
     * @return true 表示必须声明 keyword 能力
     */
    public static boolean keywordRequired(String loadMode) {
        return LOAD_MODE_PAGED.equals(loadMode);
    }

    /**
     * 该加载方式是否允许空关键字取数（全量与逐级都不依赖关键字）
     *
     * @param loadMode 选项加载方式
     * @return true 表示空关键字也要正常取数
     */
    public static boolean allowsEmptyKeyword(String loadMode) {
        return !LOAD_MODE_PAGED.equals(loadMode);
    }
}
