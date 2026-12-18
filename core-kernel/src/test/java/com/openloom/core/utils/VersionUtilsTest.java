package com.openloom.core.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 版本号取号与展示口径的纯函数钉子（页面/接口/视图/任务四域共用）
 *
 * <p>「最新版本」是展示值（max(当前生效, 版本表最大)），取号必须额外计入 maxVersion：
 * 删除最新非生效版本后展示值会回落，若取号也按展示值算，下一个版本号就会与已删除版本重号。</p>
 */
class VersionUtilsTest {

    @Test
    void nextVersionIsOneAboveAllKnownVersions() {
        //当前生效、历史最大、版本表最大三者取最大再 +1
        assertEquals(11, VersionUtils.nextVersion(8, 8, 10));
        assertEquals(6, VersionUtils.nextVersion(2, 5, 3));
        //maxVersion 不回退：历史最大高于当前生效与版本表时仍以它为准，避免重号
        assertEquals(13, VersionUtils.nextVersion(12, 8, 10));
    }

    @Test
    void nextVersionStartsFromOneWhenNoVersionExists() {
        assertEquals(1, VersionUtils.nextVersion(null, null, null));
        assertEquals(1, VersionUtils.nextVersion(0, 0, 0));
    }

    @Test
    void latestVersionIgnoresMaxVersion() {
        //展示口径只看当前生效与版本表现存最大：删除最新非生效版本后「最新」应回落
        assertEquals(10, VersionUtils.latestVersion(8, 10));
        assertEquals(10, VersionUtils.latestVersion(10, 8));
        assertEquals(0, VersionUtils.latestVersion(null, null));
        assertEquals(3, VersionUtils.latestVersion(null, 3));
    }

    @Test
    void neverPublishedAlwaysCreatesFirstVersion() {
        //存量数据 version 为空/0：即使无草稿、内容与主表一致，也必须发布出 v1
        assertTrue(VersionUtils.shouldCreateVersion(false, null, "same", "same"));
        assertTrue(VersionUtils.shouldCreateVersion(false, 0, "same", "same"));
    }

    @Test
    void publishedWithSameContentSkipsNewVersion() {
        //已发布且无草稿、内容未变：保留「内容未变化，无需发布」原语义
        assertFalse(VersionUtils.shouldCreateVersion(false, 1, "same", "same"));
        assertFalse(VersionUtils.shouldCreateVersion(false, 3, null, null));
    }

    @Test
    void draftOrChangedContentCreatesVersion() {
        //有草稿必发版；内容变化必发版
        assertTrue(VersionUtils.shouldCreateVersion(true, 1, "same", "same"));
        assertTrue(VersionUtils.shouldCreateVersion(false, 1, "new", "old"));
        assertTrue(VersionUtils.shouldCreateVersion(false, 1, "content", null));
    }
}
