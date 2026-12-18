package com.openloom.standalone.service;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.file.FileDTO;
import com.openloom.core.domain.file.FileName;
import com.openloom.core.domain.file.FileQuery;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.ReadOnlyFile;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SVG 内容消毒逻辑测试。
 */
class SvgSanitizerTest {

    private final IFileService fileService = new IFileService() {
        @Override
        public Long save(byte[] data, String fileName, @Nullable String hash) {
            return null;
        }

        @Override
        public Long save(File file, String fileName, @Nullable String hash) {
            return null;
        }

        @Override
        public Long save(File file, String fileName, @Nullable String hash, @Nullable LocalDateTime expireTime) {
            return null;
        }

        @Override
        public Long save(InputStream is, String fileName, String hash, long size) {
            return null;
        }

        @Override
        public ReadOnlyFile readFile(Long fileId) {
            return null;
        }

        @Override
        public byte[] readBytes(Long fileId) {
            return new byte[0];
        }

        @Override
        public void readToResponse(Long fileId, org.noear.solon.core.handle.Context context, Boolean attachment) {
        }

        @Override
        public String getName(Long fileId) {
            return "";
        }

        @Override
        public Long getCompIdById(Long fileId) {
            return null;
        }

        @Override
        public List<FileName> getNameList(List<Long> fileIds) {
            return List.of();
        }

        @Override
        public void delete(Long fileId) {
        }

        @Override
        public void deleteOrphanedFiles(int days) {
        }

        @Override
        public int deleteExpiredFiles() {
            return 0;
        }

        @Override
        public Long getFilePathId(String hash, long fileSize) {
            return null;
        }

        @Override
        public EasyPageResult<FileDTO> getFilePageList(FileQuery query) {
            return null;
        }

        @Override
        public Long save(byte[] data, String fileName, @Nullable String hash, @Nullable String source,
                         @Nullable LocalDateTime expireTime) {
            return null;
        }

        @Override
        public FileDeleteResult deleteFilesBySource(String source, @Nullable LocalDateTime expireBefore) {
            return new FileDeleteResult(0, 0L);
        }

        @Override
        public int deleteDeletedFilesBySource(String source, int days) {
            return 0;
        }
    };

    @Test
    void removesScriptTagFromSvg() {
        var input = "<svg><script>alert(1)</script><rect width=\"100\" height=\"100\"/></svg>";
        var output = new String(fileService.sanitizeSvg(input.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
        assertFalse(output.contains("<script"), "script 标签应被删除");
        assertFalse(output.contains("alert"), "脚本内容应被删除");
        assertTrue(output.contains("<rect"), "正常图形应保留");
    }

    @Test
    void removesEventHandlersFromSvg() {
        var input = "<svg onload=\"alert(1)\" onclick=\"alert(2)\"><circle r=\"50\"/></svg>";
        var output = new String(fileService.sanitizeSvg(input.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
        assertFalse(output.contains("onload"), "onload 应被删除");
        assertFalse(output.contains("onclick"), "onclick 应被删除");
        assertTrue(output.contains("<circle"), "正常图形应保留");
    }

    @Test
    void removesJavaScriptProtocolFromHref() {
        var input = "<svg><a xlink:href=\"javascript:alert(1)\"><rect/></a></svg>";
        var output = new String(fileService.sanitizeSvg(input.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
        assertFalse(output.contains("javascript:"), "javascript: 协议应被删除");
    }

    @Test
    void removesForeignObjectAndIframe() {
        var input = "<svg><foreignObject><iframe src=\"x\"></iframe></foreignObject><rect/></svg>";
        var output = new String(fileService.sanitizeSvg(input.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
        assertFalse(output.contains("<foreignObject"), "foreignObject 应被删除");
        assertFalse(output.contains("<iframe"), "iframe 应被删除");
        assertTrue(output.contains("<rect"), "正常图形应保留");
    }

    @Test
    void preservesNormalVectorGraphic() {
        var input = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"100\" height=\"100\"><rect x=\"10\" y=\"10\" width=\"80\" height=\"80\" fill=\"red\"/></svg>";
        var output = new String(fileService.sanitizeSvg(input.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
        assertTrue(output.contains("<svg"), "svg 根应保留");
        assertTrue(output.contains("<rect"), "rect 应保留");
        assertTrue(output.contains("fill=\"red\""), "样式属性应保留");
    }

    @Test
    void handlesEmptyAndNullInput() {
        assertNull(fileService.sanitizeSvg((byte[]) null), "null 输入原样返回 null");
        assertEquals(0, fileService.sanitizeSvg(new byte[0]).length, "空输入返回空数组");
    }
}
