package com.openloom.core.utils;

import java.util.Objects;

/**
 * 版本号计算工具（页面/接口/视图/任务统一口径）
 */
public final class VersionUtils {
    private VersionUtils() {
    }

    /**
     * 计算下一个版本号：max(maxVersion, 当前生效版本, 版本表现存最大版本) + 1
     *
     * @param maxVersion        历史最大版本号（仅用于取号，不回退）
     * @param currentVersion    当前生效版本号
     * @param latestRowVersion  版本表现存最大版本号
     * @return 下一个版本号
     */
    public static int nextVersion(Integer maxVersion, Integer currentVersion, Integer latestRowVersion) {
        return Math.max(Math.max(nvl(maxVersion), nvl(currentVersion)), nvl(latestRowVersion)) + 1;
    }

    /**
     * 计算展示用的最新版本号：max(当前生效版本, 版本表现存最大版本)
     *
     * @param currentVersion   当前生效版本号
     * @param latestRowVersion 版本表现存最大版本号
     * @return 最新版本号
     */
    public static int latestVersion(Integer currentVersion, Integer latestRowVersion) {
        return Math.max(nvl(currentVersion), nvl(latestRowVersion));
    }

    /**
     * 判断发布时是否应生成新版本
     *
     * <p>从未发布（当前生效版本为空或小于 1）时必须生成首个版本：此时主表内容只是存量数据，
     * 尚未进入版本体系，不能按「内容未变化」跳过。</p>
     *
     * @param hasDraft       是否存在未发布草稿
     * @param currentVersion 当前生效版本号（空/0 表示从未发布）
     * @param content        本次待发布内容
     * @param currentContent 当前生效内容
     * @return true=需要生成新版本；false=已发布且无草稿、内容未变化
     */
    public static boolean shouldCreateVersion(boolean hasDraft, Integer currentVersion,
                                              String content, String currentContent) {
        return hasDraft || currentVersion == null || currentVersion < 1
                || !Objects.equals(content, currentContent);
    }

    private static int nvl(Integer value) {
        return value == null ? 0 : value;
    }
}
