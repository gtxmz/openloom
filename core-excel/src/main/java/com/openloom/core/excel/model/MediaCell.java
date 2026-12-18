package com.openloom.core.excel.model;

import java.util.List;

/**
 * 富单元格载荷：支持纯文本、超链接、内嵌图片及其组合。
 * <p>图片锚点沿用现有导出布局的语义：{@code left/top} 为距单元格左/上边缘的像素，
 * {@code right/bottom} 为距单元格右/下边缘的像素。</p>
 */
public final class MediaCell {
    /**
     * 内嵌图片：字节 + 相对单元格四边的像素偏移
     *
     * @param data   图片字节（PNG/JPEG）
     * @param left   距左边缘像素
     * @param top    距上边缘像素
     * @param right  距右边缘像素
     * @param bottom 距下边缘像素
     */
    public record Image(byte[] data, int left, int top, int right, int bottom) {
    }

    /**
     * 内嵌图片（无文本）
     */
    private final List<Image> images;
    /**
     * 展示文本（可能为空）
     */
    private final String text;
    /**
     * 超链接地址（可能为空）
     */
    private final String url;

    /**
     * @param images 内嵌图片
     * @param text   展示文本
     * @param url    超链接地址
     */
    private MediaCell(List<Image> images, String text, String url) {
        this.images = images == null ? List.of() : List.copyOf(images);
        this.text = text;
        this.url = url;
    }

    /**
     * 纯图片单元格。
     *
     * @param images 内嵌图片
     * @return 单元格载荷
     */
    public static MediaCell ofImages(List<Image> images) {
        return new MediaCell(images, null, null);
    }

    /**
     * 文本单元格（可带超链接）。
     *
     * @param text 展示文本
     * @param url  超链接地址（可为空）
     * @return 单元格载荷
     */
    public static MediaCell ofText(String text, String url) {
        return new MediaCell(List.of(), text, url);
    }

    /**
     * 图片 + 文本单元格（部分图片降级时使用）。
     *
     * @param images 内嵌图片
     * @param text   展示文本（降级文件名）
     * @param url    超链接地址（可为空）
     * @return 单元格载荷
     */
    public static MediaCell ofImagesAndText(List<Image> images, String text, String url) {
        return new MediaCell(images, text, url);
    }

    /**
     * 内嵌图片。
     *
     * @return 图片列表
     */
    public List<Image> getImages() {
        return images;
    }

    /**
     * 展示文本。
     *
     * @return 文本，可能为 null
     */
    public String getText() {
        return text;
    }

    /**
     * 超链接地址。
     *
     * @return 地址，可能为 null
     */
    public String getUrl() {
        return url;
    }
}
