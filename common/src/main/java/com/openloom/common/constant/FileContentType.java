package com.openloom.common.constant;

import com.openloom.common.utils.StringUtils;

import java.util.Set;

public enum FileContentType {

    // 文本
    TXT("txt", "text/plain"),

    // 文档
    PDF("pdf", "application/pdf"),
    DOC("doc", "application/msword"),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    XLS("xls", "application/vnd.ms-excel"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    PPT("ppt", "application/vnd.ms-powerpoint"),
    PPTX("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),

    // 图片
    JPG("jpg", "image/jpeg"),
    JPEG("jpeg", "image/jpeg"),
    PNG("png", "image/png"),
    GIF("gif", "image/gif"),
    WEBP("webp", "image/webp"),
    BMP("bmp", "image/bmp"),
    SVG("svg", "image/svg+xml"),
    ICO("ico", "image/x-icon"),

    // 音频
    MP3("mp3", "audio/mpeg"),
    WAV("wav", "audio/wav"),
    OGG("ogg", "audio/ogg"),

    // 视频
    MP4("mp4", "video/mp4"),
    AVI("avi", "video/x-msvideo"),
    MKV("mkv", "video/x-matroska"),
    FLV("flv", "video/x-flv"),

    // 压缩包
    ZIP("zip", "application/zip"),
    RAR("rar", "application/vnd.rar"),
    SEVEN_Z("7z", "application/x-7z-compressed"),
    TAR("tar", "application/x-tar"),
    GZ("gz", "application/gzip"),
    TGZ("tgz", "application/x-gzip"),

    // 通用二进制
    BIN("bin", "application/octet-stream"),
    ;

    /**
     * 允许浏览器 inline 预览的安全 MIME 类型。
     * <p>image/svg+xml 已纳入白名单，但后端会在写入/读取时对 SVG 内容做白名单消毒（移除脚本、
     * SMIL 动画、外部引用等可执行面），且消毒结果带版本号，见 {@link #SVG_SANITIZER_VERSION}。</p>
     * <p>application/pdf、text/html 等可脚本化/可执行类型明确不放行。</p>
     */
    public static final Set<String> SAFE_INLINE_CONTENT_TYPES;

    /**
     * SVG 消毒器版本号：升级消毒器实现时递增。
     * <p>文件打标（sys_file.svg_sanitized_version）记录消毒时使用的版本，
     * inline 预览时版本号低于本常量的文件（含历史数据为 null）一律重新消毒，
     * 避免旧消毒器放行的可执行内容继续生效。</p>
     */
    public static final int SVG_SANITIZER_VERSION = 2;

    /**
     * SVG 内 href/xlink:href 允许的外部图片来源主机白名单（仅 https，精确匹配主机名）。
     * <p>默认为空集合即「拒绝一切外部引用」（fail-closed）；确实需要引用外部图片的环境，
     * 在此登记受信主机名。片段引用（#id）不受本白名单限制。</p>
     */
    public static final Set<String> SVG_HREF_TRUSTED_HOSTS = Set.of();

    static {
        var set = new java.util.HashSet<String>();
        set.add(TXT.contentType);
        set.add(JPG.contentType);
        set.add(JPEG.contentType);
        set.add(PNG.contentType);
        set.add(GIF.contentType);
        set.add(WEBP.contentType);
        set.add(BMP.contentType);
        set.add(ICO.contentType);
        set.add(SVG.contentType);
        SAFE_INLINE_CONTENT_TYPES = java.util.Collections.unmodifiableSet(set);
    }

    private final String suffix;
    private final String contentType;

    FileContentType(String suffix, String contentType) {
        this.suffix = suffix;
        this.contentType = contentType;
    }

    public String suffix() {
        return suffix;
    }

    public String contentType() {
        return contentType;
    }

    // 根据后缀获取 contentType，找不到返回 octet-stream
    public static String getContentTypeBySuffix(String suffix) {
        if (suffix == null) return BIN.contentType;
        String s = suffix.toLowerCase().replace(".", "");
        for (FileContentType ct : values()) {
            if (ct.suffix.equals(s)) {
                return ct.contentType;
            }
        }
        return BIN.contentType;
    }

    //根据文件名获取contentType
    public static String getContentTypeByFileName(String fileName) {
        if (StringUtils.isEmpty(fileName)) {
            return BIN.contentType;
        }
        int lastIndex = fileName.lastIndexOf(".");
        if (lastIndex == -1 || lastIndex == fileName.length() - 1) {
            return BIN.contentType;
        }
        return getContentTypeBySuffix(fileName.substring(lastIndex + 1));
    }

    /**
     * 判断 MIME 类型是否可以安全地在浏览器 inline 预览。
     *
     * @param contentType MIME 类型
     * @return true 表示允许 inline；false 表示应强制按附件下载
     */
    public static boolean isSafeForInline(String contentType) {
        if (StringUtils.isEmpty(contentType)) {
            return false;
        }
        return SAFE_INLINE_CONTENT_TYPES.contains(contentType.toLowerCase());
    }
}
