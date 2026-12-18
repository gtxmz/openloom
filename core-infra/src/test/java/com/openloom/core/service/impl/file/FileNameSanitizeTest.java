package com.openloom.core.service.impl.file;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 文件名消毒与响应头相关逻辑的单元测试。
 */
class FileNameSanitizeTest {

    @Test
    void sanitizeFileNameRemovesControlCharacters() {
        assertEquals("evil__.svg", AbstractFileService.sanitizeFileNameForHeader("evil\r\n.svg"));
        assertEquals("evil_.svg", AbstractFileService.sanitizeFileNameForHeader("evil\n.svg"));
        assertEquals("evil_.svg", AbstractFileService.sanitizeFileNameForHeader("evil\t.svg"));
    }

    @Test
    void sanitizeFileNamePreservesLiteralPercentSequences() {
        // 字面量 %0D%0A 应保留，后续由 URLEncoder / encodeRfc5987 编码为 %250D%250A
        assertEquals("evil%0D%0A.svg", AbstractFileService.sanitizeFileNameForHeader("evil%0D%0A.svg"));
    }

    @Test
    void sanitizeFileNameHandlesNullAndEmpty() {
        assertEquals("", AbstractFileService.sanitizeFileNameForHeader(null));
        assertEquals("", AbstractFileService.sanitizeFileNameForHeader(""));
    }

    @Test
    void sanitizeFileNamePreservesCommonCharacters() {
        assertEquals("中文 文件名 (1).png", AbstractFileService.sanitizeFileNameForHeader("中文 文件名 (1).png"));
        assertEquals("file@#$.png", AbstractFileService.sanitizeFileNameForHeader("file@#$.png"));
    }

    @Test
    void controlCharacterReplacementUsesUnderscore() {
        var input = "a\0b\u007Fc";
        assertEquals("a_b_c", AbstractFileService.sanitizeFileNameForHeader(input));
    }
}
