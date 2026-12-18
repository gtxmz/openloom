package com.openloom.core.service.file;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.constant.FileContentType;
import com.openloom.core.domain.file.FileDTO;
import com.openloom.core.domain.file.FileName;
import com.openloom.core.domain.file.FileQuery;
import com.openloom.core.service.ReadOnlyFile;
import org.jspecify.annotations.Nullable;
import org.noear.solon.core.handle.Context;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.parser.Parser;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 本文件服务是基础服务，不会校验权限，需要各个业务服务自己校验
 */
public interface IFileService {
    /**
     * 保存文件
     *
     * @param data     文件内容
     * @param fileName 文件名
     * @param hash     文件内容哈希（可为空，为空则以data来计算hash）
     * @return 文件ID
     */
    Long save(byte[] data, String fileName, @Nullable String hash);

    /**
     * 保存文件
     *
     * @param file     文件的File对象
     * @param fileName 文件名（可选）为空则取file.getName()
     * @param hash     文件内容哈希（可为空，为空则以data来计算hash）
     * @return 文件ID
     */
    Long save(File file, String fileName, @Nullable String hash);

    /**
     * 保存带有效期的文件：到期后由定时任务调用 {@link #deleteExpiredFiles()} 逻辑删除
     *
     * @param file       文件的File对象
     * @param fileName   文件名（可选）为空则取file.getName()
     * @param hash       文件内容哈希（可为空，为空则以data来计算hash）
     * @param expireTime 自动删除时间（为空表示永久保留）
     * @return 文件ID
     */
    Long save(File file, String fileName, @Nullable String hash, @Nullable LocalDateTime expireTime);

    /**
     * 保存带来源与有效期的文件（大文件流式写入，不整读入内存）
     *
     * @param file       文件对象
     * @param fileName   文件名
     * @param hash       文件内容哈希（为空则按内容计算）
     * @param source     文件来源
     * @param expireTime 自动删除时间（为空表示永久保留）
     * @return 文件ID
     */
    default Long save(File file, String fileName, @Nullable String hash, @Nullable String source,
                      @Nullable LocalDateTime expireTime) {
        throw new UnsupportedOperationException(getClass().getName() + " 未提供带来源的文件保存实现");
    }

    /**
     * 保存文件
     *
     * @param is       输入流
     * @param fileName 文件名
     * @param hash     文件哈希
     * @param size     文件大小
     * @return 文件ID
     */
    Long save(InputStream is, String fileName, String hash, long size);

    /**
     * 读取文件
     *
     * @param fileId 文件ID
     * @return 文件File对象
     */
    ReadOnlyFile readFile(Long fileId);

    /**
     * 读取文件
     *
     * @param fileId 文件ID
     * @return 文件内容
     */
    byte[] readBytes(Long fileId);

    /**
     * 读取文件到当前http请求响应中
     *
     * @param fileId     文件ID
     * @param context    http上下文
     * @param attachment 是否附件（Content-disposition请求头），可为空，默认为true（作为附件下载，如果为false，则可浏览器预览（浏览器支持的话））。
     *                   当传 false 时，仅当文件 MIME 类型属于 {@link #isSafeForInline(String)} 白名单才 inline 预览；
     *                   不在白名单的类型会被强制按附件下载，防止同域脚本执行与钓鱼风险。
     */
    void readToResponse(Long fileId, Context context, Boolean attachment);

    /**
     * 获取文件名
     *
     * @param fileId 文件ID
     * @return 文件名
     */
    String getName(Long fileId);

    /**
     * 按主键查询文件所属的公司/租户ID，忽略租户过滤。
     * 供无用户上下文的场景（如免登录取流接口）先行建立租户上下文使用，
     * 调用方须自行完成访问控制，本方法不做任何权限校验
     *
     * @param fileId 文件ID
     * @return 公司/租户ID，文件不存在时返回null
     */
    Long getCompIdById(Long fileId);

    /**
     * 根据文件id列表批量获取文件名
     * @param fileIds 文件id列表
     * @return 文件名列表
     */
    List<FileName> getNameList(List<Long> fileIds);

    /**
     * 删除文件
     *
     * @param fileId 文件ID
     */
    void delete(Long fileId);

    /**
     * 删除失去引用的文件（sys_file_path中的已删除但是磁盘文件未删除的）
     *
     * @param days 过期天数
     */
    void deleteOrphanedFiles(int days);

    /**
     * 逻辑删除已到期的文件（创建时通过带 expireTime 的保存方法设置）
     * <p>物理文件不在此处删除：sys_file_path 无引用后转为逻辑删除，再由 {@link #deleteOrphanedFiles(int)} 按保留期清理磁盘。</p>
     *
     * @return 本次逻辑删除的文件数量
     */
    int deleteExpiredFiles();

    /**
     * 根据文件内容的md5值及文件大小查询文件路径ID
     *
     * @param hash     文件内容的哈希值（md5）
     * @param fileSize 文件大小
     * @return 文件路径ID，如果不为null则说明文件已存在
     */
    Long getFilePathId(String hash, long fileSize);

    /**
     * 获取文件列表
     *
     * @param query 查询条件
     * @return 文件列表
     */
    EasyPageResult<FileDTO> getFilePageList(FileQuery query);

    /**
     * 保存带来源与过期时间的文件。
     * <p>供系统内部文件使用（例如日志正文）：来源用于区分业务文件，系统内部文件不出现在文件管理列表；
     * 过期时间到后由平台定时任务逻辑删除。</p>
     *
     * @param data       文件内容
     * @param fileName   文件名
     * @param hash       文件内容哈希（可为空，为空则按 data 计算）
     * @param source     文件来源，为空按业务文件处理
     * @param expireTime 自动删除时间（为空表示永久保留）
     * @return 文件ID
     */
    Long save(byte[] data, String fileName, @Nullable String hash, @Nullable String source,
              @Nullable LocalDateTime expireTime);

    /**
     * 按来源逻辑删除文件（系统内部回收用，不分租户）。
     * <p>物理文件不在此处删除：sys_file_path 无引用后转为逻辑删除，再由
     * {@link #deleteOrphanedFiles(int)} 按保留期清理磁盘。</p>
     *
     * @param source       文件来源
     * @param expireBefore 只删除自动删除时间早于该时间的文件，为空表示删除该来源的全部文件
     * @return 删除的文件数与对应字节数
     */
    FileDeleteResult deleteFilesBySource(String source, @Nullable LocalDateTime expireBefore);

    /**
     * 物理删除已逻辑删除超过指定天数的指定来源文件记录，避免系统内部文件的行长期堆积。
     *
     * @param source 文件来源
     * @param days   逻辑删除后的保留天数
     * @return 删除的记录数
     */
    int deleteDeletedFilesBySource(String source, int days);

    /**
     * 按来源删除文件的结果
     *
     * @param files 删除的文件数
     * @param bytes 释放的字节数
     */
    record FileDeleteResult(int files, long bytes) {
    }

    /**
     * 判断指定 MIME 类型是否可以安全 inline 预览。
     * <p>委托给 {@link com.openloom.common.constant.FileContentType#isSafeForInline(String)}。</p>
     *
     * @param contentType 推断出的 MIME 类型
     * @return true 表示允许浏览器 inline 预览
     */
    default boolean isSafeForInline(String contentType) {
        return FileContentType.isSafeForInline(contentType);
    }

    /**
     * SVG 消毒：白名单式清洗，只保留矢量图形元素与几何/样式属性。
     * <p>处理口径：</p>
     * <ul>
     *     <li>元素白名单（{@link #SVG_ALLOWED_TAGS}）：svg/g/path/rect/circle/ellipse/line/polyline/polygon/
     *     text/tspan/title/desc 与渐变、裁剪、符号等纯矢量元素；白名单外元素整棵删除，
     *     因此 script/style/foreignObject/iframe/object/embed/form 以及 SMIL
     *     （animate/animateTransform/set）都会被清除；</li>
     *     <li>属性白名单（{@link #SVG_ALLOWED_ATTRS}）：几何、变换、呈现与渐变属性；on* 事件属性、
     *     xml:base 等不在白名单内的一律删除；</li>
     *     <li>href/xlink:href/src 只允许 #fragment 与受信 https 主机（{@code SVG_HREF_TRUSTED_HOSTS}），
     *     判定前先剥离空白/控制字符并做 URL 解码，避免 javascript:&#9; / %6a 等绕过；</li>
     *     <li>style 属性中若出现 javascript:/vbscript:/expression( 或指向外部的 url(...) 则整体删除。</li>
     * </ul>
     *
     * @param content SVG 原始字节
     * @return 消毒后的 SVG 字节
     */
    default byte[] sanitizeSvg(byte[] content) {
        if (content == null || content.length == 0) {
            return content;
        }
        var doc = Jsoup.parse(new String(content, StandardCharsets.UTF_8), "", Parser.xmlParser());
        sanitizeSvgDocument(doc);
        return doc.outerHtml().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * SVG 允许保留的元素白名单（小写比较）：只留矢量图形与文本描述。
     * <p>SMIL 动画（animate/animateTransform/set）、脚本、样式表、foreignObject 等一律不在白名单内。</p>
     */
    Set<String> SVG_ALLOWED_TAGS = Set.of(
            "svg", "g", "defs", "symbol", "use",
            "path", "rect", "circle", "ellipse", "line", "polyline", "polygon",
            "text", "tspan", "title", "desc",
            "lineargradient", "radialgradient", "stop",
            "clippath", "mask", "pattern", "marker");

    /**
     * SVG 允许保留的属性白名单（小写比较）：几何、变换、呈现样式与渐变/裁剪相关。
     * <p>href/xlink:href/src/style 需额外做取值校验，不在本集合中直接放行。</p>
     */
    Set<String> SVG_ALLOWED_ATTRS = Set.of(
            "id", "class", "transform", "d", "points", "viewbox", "preserveaspectratio", "version",
            "x", "y", "x1", "y1", "x2", "y2", "cx", "cy", "r", "rx", "ry", "width", "height", "dx", "dy",
            "fill", "fill-opacity", "fill-rule", "stroke", "stroke-width", "stroke-opacity", "stroke-linecap",
            "stroke-linejoin", "stroke-dasharray", "stroke-dashoffset", "stroke-miterlimit", "opacity", "color",
            "stop-color", "stop-opacity", "offset", "gradientunits", "gradienttransform", "patternunits",
            "patterncontentunits", "markerwidth", "markerheight", "markerunits", "refx", "refy", "orient",
            "clip-path", "clip-rule", "clippathunits", "mask", "maskunits", "maskcontentunits",
            "font-family", "font-size", "font-weight", "font-style", "text-anchor", "dominant-baseline",
            "letter-spacing", "word-spacing", "text-decoration",
            "xmlns", "xmlns:xlink");

    /**
     * 收集 href 类属性名（需做地址白名单校验）
     */
    Set<String> SVG_HREF_ATTRS = Set.of("href", "xlink:href", "src");

    /**
     * SVG 消毒（输入流版本）。
     *
     * @param content SVG 原始输入流
     * @return 消毒后的 SVG 输入流
     * @throws IOException 读取输入流失败
     */
    default InputStream sanitizeSvg(InputStream content) throws IOException {
        if (content == null) {
            return null;
        }
        var bytes = content.readAllBytes();
        return new ByteArrayInputStream(sanitizeSvg(bytes));
    }

    /**
     * 对已经解析的 SVG Document 进行白名单消毒。
     *
     * @param doc jsoup 解析后的 SVG 文档
     */
    default void sanitizeSvgDocument(Document doc) {
        if (doc == null) {
            return;
        }
        //快照遍历：删除父元素会把子元素一并从文档中摘下，故先拷贝集合、再按 parent 是否仍在判断
        for (var element : new ArrayList<>(doc.getAllElements())) {
            if (element instanceof Document || element.parent() == null) {
                continue;
            }
            var tag = element.tagName().toLowerCase(Locale.ROOT);
            if (!SVG_ALLOWED_TAGS.contains(tag)) {
                //白名单外元素整棵删除（SMIL 动画、脚本、外框、样式表等）
                element.remove();
                continue;
            }
            //属性逐个判定，循环结束后统一删除，避免迭代中修改集合
            var attrsToRemove = new ArrayList<String>();
            for (var attr : element.attributes().asList()) {
                var key = attr.getKey();
                if (!isAllowedSvgAttribute(key.toLowerCase(Locale.ROOT), attr.getValue())) {
                    attrsToRemove.add(key);
                }
            }
            for (var key : attrsToRemove) {
                element.removeAttr(key);
            }
        }
    }

    /**
     * 判定单个 SVG 属性是否允许保留
     *
     * @param key      属性名（已转小写）
     * @param value    属性值
     * @return true=保留
     */
    default boolean isAllowedSvgAttribute(String key, String value) {
        if (SVG_HREF_ATTRS.contains(key)) {
            return isAllowedSvgHref(value);
        }
        if ("style".equals(key)) {
            return isAllowedSvgStyle(value);
        }
        return SVG_ALLOWED_ATTRS.contains(key);
    }

    /**
     * 判定 href/xlink:href/src 取值是否安全：只允许 #fragment 与受信主机的 https 绝对地址。
     * <p>判定前先剥离空白与控制字符并做 URL 解码（两轮），因此 javascript:&#9;、&#10;、
     * %6aavascript:、前后插入空白等变体都无法绕过。</p>
     *
     * @param raw 原始属性值
     * @return true=允许保留
     */
    default boolean isAllowedSvgHref(String raw) {
        var value = normalizeSvgReference(raw);
        if (value.isEmpty()) {
            return false;
        }
        if (value.charAt(0) == '#') {
            //片段引用仅指向文档内元素，不产生外部请求
            return true;
        }
        if (!value.regionMatches(true, 0, "https://", 0, 8)) {
            //data:/javascript:/vbscript:/file: 以及所有 http 明文地址一律拒绝
            return false;
        }
        var host = hostOf(value);
        return host != null && FileContentType.SVG_HREF_TRUSTED_HOSTS.contains(host);
    }

    /**
     * 判定 style 属性是否允许保留：出现脚本协议、expression( 或非片段 url(...) 时整体删除
     *
     * @param raw 原始 style 值
     * @return true=保留
     */
    default boolean isAllowedSvgStyle(String raw) {
        var value = normalizeSvgReference(raw);
        if (value.isEmpty()) {
            return false;
        }
        var lower = value.toLowerCase(Locale.ROOT);
        if (lower.contains("javascript:") || lower.contains("vbscript:") || lower.contains("expression(")) {
            return false;
        }
        var urlIndex = lower.indexOf("url(");
        while (urlIndex >= 0) {
            var end = lower.indexOf(')', urlIndex);
            var target = end < 0 ? lower.substring(urlIndex + 4) : lower.substring(urlIndex + 4, end);
            if (!target.startsWith("#")) {
                //style 中的外部 url(...) 可能触发外部请求或再套一层协议，保守删除整个属性
                return false;
            }
            urlIndex = lower.indexOf("url(", end < 0 ? lower.length() : end);
        }
        return true;
    }

    /**
     * 归一化 SVG 引用串：反复剥离空白与控制字符并做 URL 解码
     *
     * @param raw 原始串
     * @return 归一化后的串（无空白与控制字符）
     */
    static String normalizeSvgReference(String raw) {
        if (raw == null) {
            return "";
        }
        var current = raw;
        for (int i = 0; i < 2; i++) {
            current = stripSvgControlChars(current);
            if (current.indexOf('%') < 0) {
                break;
            }
            try {
                current = URLDecoder.decode(current, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                //非法百分号编码：保留剥离后的原文，交由后续协议判定拒绝
                break;
            }
        }
        return stripSvgControlChars(current);
    }

    /**
     * 剥离空白与控制字符（含 XML 实体解码后的 \t \n \r，它们是 javascript: 前缀判定的经典绕过手段）
     *
     * @param text 原串
     * @return 去掉空白与控制字符后的串
     */
    static String stripSvgControlChars(String text) {
        var builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            var c = text.charAt(i);
            if (c <= 0x20 || c == 0x7f) {
                continue;
            }
            builder.append(c);
        }
        return builder.toString();
    }

    /**
     * 取 URL 主机名（小写），解析失败返回 null
     *
     * @param url 绝对地址
     * @return 主机名
     */
    static String hostOf(String url) {
        try {
            var uri = URI.create(url);
            var host = uri.getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * RFC5987 文件名编码，用于 Content-Disposition filename*
     */
    default String encodeRfc5987(String str) {
        StringBuilder sb = new StringBuilder();
        for (char c : str.toCharArray()) {
            if ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || c == '-' || c == '.' || c == '_' || c == '~') {
                sb.append(c);
            } else {
                byte[] bytes = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    sb.append("%").append(String.format("%02X", b & 0xFF));
                }
            }
        }
        return sb.toString();
    }
}
