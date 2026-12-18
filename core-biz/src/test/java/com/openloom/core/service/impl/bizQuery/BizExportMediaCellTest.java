package com.openloom.core.service.impl.bizQuery;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.bizQuery.BizExportCellType;
import com.openloom.core.domain.bizQuery.BizQueryPlanDTO;
import com.openloom.core.domain.file.FileDTO;
import com.openloom.core.domain.file.FileName;
import com.openloom.core.domain.file.FileQuery;
import com.openloom.core.excel.model.MediaCell;
import com.openloom.core.service.ReadOnlyFile;
import com.openloom.core.service.file.IFileService;
import org.junit.jupiter.api.Test;
import org.noear.solon.core.handle.Context;

import java.io.File;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 导出图片/文件单元格：取值解析（单值、集合、JSON 数组文本）、图片尺寸解析、列类型对齐与单元格渲染。
 * <p>纯逻辑用例，文件服务用内存假实现，不启动 Solon 容器、不连库。</p>
 */
class BizExportMediaCellTest {

    /**
     * 站点根地址（测试固定值，避免依赖请求上下文）
     */
    private static final String BASE_URL = "http://open-loom.test:8080";

    @Test
    void fileIdsParsedFromSingleValue() {
        assertEquals(List.of(123L), BizQueryService.fileIdsOf(123L));
        assertEquals(List.of(123L), BizQueryService.fileIdsOf("123"));
    }

    @Test
    void fileIdsParsedFromCollectionAndArray() {
        assertEquals(List.of(1L, 2L), BizQueryService.fileIdsOf(List.of(1, "2")));
        assertEquals(List.of(1L, 2L), BizQueryService.fileIdsOf(new Object[]{1, 2}));
    }

    @Test
    void fileIdsParsedFromJsonArrayText() {
        //数组字段按 JSON 数组文本落库，两种形态都要能解析
        assertEquals(List.of(1L, 2L, 3L), BizQueryService.fileIdsOf("[1,2,3]"));
        assertEquals(List.of(1L, 2L), BizQueryService.fileIdsOf("1, 2"));
    }

    @Test
    void nonNumericValuesAreIgnored() {
        //字段里混入非 ID 文本时按无附件处理，不中断导出
        assertTrue(BizQueryService.fileIdsOf("abc").isEmpty());
        assertEquals(List.of(1L), BizQueryService.fileIdsOf("[1,abc]"));
        assertTrue(BizQueryService.fileIdsOf(null).isEmpty());
    }

    @Test
    void rowIdReadFromNumberOrText() {
        var row = new LinkedHashMap<String, Object>();
        assertNull(BizQueryService.rowIdOf(row));
        row.put("id", 42L);
        assertEquals(42L, BizQueryService.rowIdOf(row));
        row.put("id", "43");
        assertEquals(43L, BizQueryService.rowIdOf(row));
        row.put("id", "abc");
        assertNull(BizQueryService.rowIdOf(row));
    }

    @Test
    void pngSizeParsedFromHeader() {
        var size = BizQueryService.imageSize(png(320, 200));
        assertNotNull(size);
        assertEquals(320, size[0]);
        assertEquals(200, size[1]);
    }

    @Test
    void jpegSizeParsedFromSofSegment() {
        var size = BizQueryService.imageSize(jpeg(640, 480));
        assertNotNull(size);
        assertEquals(640, size[0]);
        assertEquals(480, size[1]);
    }

    @Test
    void nonImageBytesHaveNoSize() {
        //非 PNG/JPEG 一律不内嵌，由调用方降级为链接
        assertNull(BizQueryService.imageSize("not an image".getBytes()));
        assertNull(BizQueryService.imageSize(null));
    }

    @Test
    void cellTypesAlignedWithExportKeys() {
        var plan = new BizQueryPlanDTO();
        var declared = new LinkedHashMap<String, BizExportCellType>();
        declared.put("photo", BizExportCellType.IMAGE);
        declared.put("attachment", BizExportCellType.FILE);
        plan.setExportCellTypes(declared);
        //未标记的列回退文本；未出现在导出列里的标记自动忽略
        assertEquals(List.of(BizExportCellType.TEXT, BizExportCellType.IMAGE, BizExportCellType.FILE, BizExportCellType.TEXT),
                BizQueryService.resolveExportCellTypes(plan, List.of("name", "photo", "attachment", "remark")));
        assertEquals(List.of(BizExportCellType.TEXT),
                BizQueryService.resolveExportCellTypes(null, List.of("photo")));
    }

    @Test
    void imageColumnEmbedsPictureAndKeepsAnchorsInCell() {
        var service = fakeFileService(png(320, 200));
        var renderer = renderer(List.of("photo"), List.of(BizExportCellType.IMAGE), service);
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 1001L);
        row.put("photo", "[11,12]");

        var cells = renderer.line(row);
        var cellData = (MediaCell) cells.get(0);
        assertEquals(2, cellData.getImages().size());
        //锚点必须落在列宽内：右/下留白不为负
        for (var image : cellData.getImages()) {
            assertTrue(image.left() >= 0);
            assertTrue(image.right() >= 0);
            assertTrue(image.bottom() >= 0);
        }
        //两张图横向排列，第二张在第一张右侧
        assertTrue(cellData.getImages().get(1).left()
                > cellData.getImages().get(0).left());
    }

    @Test
    void imageColumnFallsBackToLinkWhenBytesUnreadable() {
        var service = fakeFileService(null);
        var renderer = renderer(List.of("photo"), List.of(BizExportCellType.IMAGE), service);
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 1001L);
        row.put("photo", 11L);

        var cellData = (MediaCell) renderer.line(row).get(0);
        assertTrue(cellData.getImages().isEmpty());
        assertEquals("photo.png", cellData.getText());
        //链接带业务上下文，缺一不可
        var address = cellData.getUrl();
        assertTrue(address.startsWith(BASE_URL + "/common/file?id=11&attachment=false"));
        assertTrue(address.contains("contextType=BIZ_DATA"));
        assertTrue(address.contains("contextId=1001"));
        assertTrue(address.contains("contextModelId=9"));
    }

    @Test
    void fileColumnWritesNamesWithLink() {
        var service = fakeFileService(null);
        var renderer = renderer(List.of("attachment"), List.of(BizExportCellType.FILE), service);
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 1001L);
        row.put("attachment", List.of(11L, 12L));

        var cellData = (MediaCell) renderer.line(row).get(0);
        assertEquals("photo.png\nphoto.png", cellData.getText());
        assertTrue(cellData.getUrl().contains("id=11&"));
    }

    @Test
    void linkOmittedWhenRowHasNoId() {
        var service = fakeFileService(null);
        var renderer = renderer(List.of("attachment"), List.of(BizExportCellType.FILE), service);
        var row = new LinkedHashMap<String, Object>();
        row.put("attachment", 11L);

        //脚本方式返回的自定义行可能没有 id，此时只写文件名不生成链接
        var cellData = (MediaCell) renderer.line(row).get(0);
        assertEquals("photo.png", cellData.getText());
        assertNull(cellData.getUrl());
    }

    @Test
    void textColumnStaysPlain() {
        var service = fakeFileService(null);
        var renderer = renderer(List.of("remark"), List.of(BizExportCellType.TEXT), service);
        var row = new LinkedHashMap<String, Object>();
        row.put("remark", "普通文本");
        assertEquals("普通文本", renderer.line(row).get(0));
    }

    /**
     * 构造导出单元格渲染器（模型ID 固定 9，便于断言链接参数）
     *
     * @param keys   导出列键
     * @param types  列类型
     * @param service 文件服务假实现
     * @return 渲染器
     */
    private static BizQueryService.ExportCellRenderer renderer(List<String> keys, List<BizExportCellType> types,
                                                              IFileService service) {
        return new BizQueryService.ExportCellRenderer(keys, types, 9L, BASE_URL, service);
    }

    /**
     * 文件服务假实现：readBytes 返回给定图片字节，getName 固定返回 photo.png
     *
     * @param image 图片字节（null 表示读取失败）
     * @return 假实现
     */
    private static IFileService fakeFileService(byte[] image) {
        return new IFileService() {
            @Override
            public Long save(byte[] data, String fileName, String hash) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Long save(File file, String fileName, String hash) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Long save(File file, String fileName, String hash, LocalDateTime expireTime) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Long save(InputStream is, String fileName, String hash, long size) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ReadOnlyFile readFile(Long fileId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public byte[] readBytes(Long fileId) {
                return image;
            }

            @Override
            public void readToResponse(Long fileId, Context context, Boolean attachment) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Long getCompIdById(Long fileId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String getName(Long fileId) {
                return "photo.png";
            }

            @Override
            public List<FileName> getNameList(List<Long> fileIds) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void delete(Long fileId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void deleteOrphanedFiles(int days) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int deleteExpiredFiles() {
                throw new UnsupportedOperationException();
            }

            @Override
            public Long getFilePathId(String hash, long fileSize) {
                throw new UnsupportedOperationException();
            }

            @Override
            public EasyPageResult<FileDTO> getFilePageList(FileQuery query) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Long save(byte[] data, String fileName, String hash, String source, LocalDateTime expireTime) {
                throw new UnsupportedOperationException();
            }

            @Override
            public FileDeleteResult deleteFilesBySource(String source, LocalDateTime expireBefore) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int deleteDeletedFilesBySource(String source, int days) {
                throw new UnsupportedOperationException();
            }
        };
    }

    /**
     * 构造最小 PNG 字节头（8 字节签名 + IHDR 长度/类型 + 宽高）
     *
     * @param width  宽
     * @param height 高
     * @return PNG 字节
     */
    private static byte[] png(int width, int height) {
        var data = new byte[33];
        data[0] = (byte) 0x89;
        data[1] = 'P';
        data[2] = 'N';
        data[3] = 'G';
        data[4] = 0x0D;
        data[5] = 0x0A;
        data[6] = 0x1A;
        data[7] = 0x0A;
        data[11] = 13;
        data[12] = 'I';
        data[13] = 'H';
        data[14] = 'D';
        data[15] = 'R';
        writeInt(data, 16, width);
        writeInt(data, 20, height);
        return data;
    }

    /**
     * 构造最小 JPEG 字节：SOI + APP0 段 + SOF0 段（含宽高）
     *
     * @param width  宽
     * @param height 高
     * @return JPEG 字节
     */
    private static byte[] jpeg(int width, int height) {
        var data = new byte[40];
        data[0] = (byte) 0xFF;
        data[1] = (byte) 0xD8;
        //APP0：marker + 长度 16
        data[2] = (byte) 0xFF;
        data[3] = (byte) 0xE0;
        data[4] = 0x00;
        data[5] = 0x10;
        //SOF0：marker + 长度 17 + 精度 + 高 + 宽
        data[20] = (byte) 0xFF;
        data[21] = (byte) 0xC0;
        data[22] = 0x00;
        data[23] = 0x11;
        data[24] = 0x08;
        data[25] = (byte) (height >> 8);
        data[26] = (byte) height;
        data[27] = (byte) (width >> 8);
        data[28] = (byte) width;
        return data;
    }

    /**
     * 写入大端 32 位整数
     *
     * @param data  目标数组
     * @param index 起始下标
     * @param value 整数值
     */
    private static void writeInt(byte[] data, int index, int value) {
        data[index] = (byte) (value >> 24);
        data[index + 1] = (byte) (value >> 16);
        data[index + 2] = (byte) (value >> 8);
        data[index + 3] = (byte) value;
    }
}
