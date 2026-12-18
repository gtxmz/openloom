package com.openloom.standalone.service;

import com.openloom.common.constant.FileContentType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件 MIME 类型 inline 安全白名单测试。
 */
class FileContentTypeTest {

    @Test
    void safeImageTypesAreAllowedForInline() {
        assertTrue(FileContentType.isSafeForInline("image/jpeg"));
        assertTrue(FileContentType.isSafeForInline("image/png"));
        assertTrue(FileContentType.isSafeForInline("image/gif"));
        assertTrue(FileContentType.isSafeForInline("image/webp"));
        assertTrue(FileContentType.isSafeForInline("image/bmp"));
        assertTrue(FileContentType.isSafeForInline("image/x-icon"));
        assertTrue(FileContentType.isSafeForInline("image/svg+xml"), "SVG 经后端消毒后允许 inline 预览");
    }

    @Test
    void plainTextIsAllowedForInline() {
        assertTrue(FileContentType.isSafeForInline("text/plain"));
    }

    @Test
    void caseIsIgnoredForInlineCheck() {
        assertTrue(FileContentType.isSafeForInline("IMAGE/PNG"));
        assertTrue(FileContentType.isSafeForInline("Text/Plain"));
    }

    @Test
    void scriptableOrExecutableTypesAreDeniedForInline() {
        assertFalse(FileContentType.isSafeForInline("application/pdf"), "PDF 可执行 JS，禁止 inline");
        assertFalse(FileContentType.isSafeForInline("text/html"), "HTML 可执行脚本，禁止 inline");
        assertFalse(FileContentType.isSafeForInline("application/xhtml+xml"));
        assertFalse(FileContentType.isSafeForInline("application/xml"));
        assertFalse(FileContentType.isSafeForInline("text/xml"));
    }

    @Test
    void nullOrEmptyTypeIsDeniedForInline() {
        assertFalse(FileContentType.isSafeForInline(null));
        assertFalse(FileContentType.isSafeForInline(""));
    }
}
