package com.openloom.core.controller;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.annotation.auth.IpLimit;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.IFileContextService;
import com.openloom.core.service.file.IFileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件在线预览地址签发测试：地址必须由后端在读权限校验通过后构造，
 * 且源地址需经UTF-8 Base64后再URL编码，否则预览服务解析出错。
 */
class CommonControllerPreviewTest {

    private static final long FILE_ID = 1234567890123L;
    private static final String SERVER = "https://preview.example.com:8012";
    private static final String SOURCE_BASE = "https://biz.example.com/api";

    private final Map<String, String> configs = new HashMap<>();
    private String fileName = "季度报告 2026.xlsx";
    private boolean readAccessDenied = false;
    private Long checkedReadId = null;
    private boolean fileNameQueried = false;
    private Long compId = 99L;

    private CommonController controller;

    @BeforeEach
    void setUp() {
        configs.put(ConfigKey.FILE_PREVIEW_SERVER, SERVER);
        configs.put(ConfigKey.FILE_PREVIEW_SOURCE_BASE, SOURCE_BASE);
        controller = new CommonController();
        controller.configService = stub(IConfigService.class, (proxy, method, args) -> {
            if ("getString".equals(method.getName())) {
                return configs.get((String) args[0]);
            }
            throw new UnsupportedOperationException(method.getName());
        });
        controller.fileContextService = stub(IFileContextService.class, (proxy, method, args) -> switch (method.getName()) {
            case "resolve" -> new FileContext(FileContextType.BIZ_DATA, 1L, 2L);
            case "checkFileReadAccess" -> {
                checkedReadId = (Long) args[0];
                if (readAccessDenied) {
                    throw new NotAllowedException("无权访问该文件");
                }
                yield null;
            }
            default -> throw new UnsupportedOperationException(method.getName());
        });
        controller.fileService = stub(IFileService.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> {
                fileNameQueried = true;
                yield fileName;
            }
            case "getCompIdById" -> compId;
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    @Test
    void previewConfigRequiresBothAddresses() {
        assertTrue(controller.previewConfig());
        configs.put(ConfigKey.FILE_PREVIEW_SERVER, "");
        assertFalse(controller.previewConfig());
        configs.put(ConfigKey.FILE_PREVIEW_SERVER, "   ");
        assertFalse(controller.previewConfig());
        configs.put(ConfigKey.FILE_PREVIEW_SERVER, SERVER);
        configs.remove(ConfigKey.FILE_PREVIEW_SOURCE_BASE);
        assertFalse(controller.previewConfig());
    }

    @Test
    void previewUrlChecksReadAccessForRequestedFile() {
        controller.previewUrl(FILE_ID);
        assertEquals(FILE_ID, checkedReadId);
    }

    @Test
    void previewUrlDoubleEncodesSourceAddress() {
        String url = controller.previewUrl(FILE_ID);
        String prefix = SERVER + "/onlinePreview?url=";
        assertTrue(url.startsWith(prefix), "预览地址须指向预览服务的 onlinePreview");
        String rawParam = url.substring(prefix.length());
        // Base64 中的 + / = 必须已百分号编码，否则查询串解析会错乱
        assertFalse(rawParam.contains("+"), "Base64 的 + 必须编码");
        assertFalse(rawParam.contains("/"), "Base64 的 / 必须编码");
        assertFalse(rawParam.contains("="), "Base64 的 = 必须编码");

        String source = new String(Base64.getDecoder().decode(URLDecoder.decode(rawParam, StandardCharsets.UTF_8)),
                StandardCharsets.UTF_8);
        assertTrue(source.startsWith(SOURCE_BASE + "/common/previewSource?id=" + FILE_ID + "&"),
                "源地址须指向免密取流接口，实际：" + source);
        assertTrue(source.contains("fullfilename="), "取流接口无扩展名，源地址必须携带 fullfilename");
        String encodedName = source.substring(source.indexOf("fullfilename=") + "fullfilename=".length());
        assertEquals(fileName, URLDecoder.decode(encodedName, StandardCharsets.UTF_8));
    }

    @Test
    void previewUrlNormalizesTrailingSlashes() {
        configs.put(ConfigKey.FILE_PREVIEW_SERVER, SERVER + "/");
        configs.put(ConfigKey.FILE_PREVIEW_SOURCE_BASE, SOURCE_BASE + "/");
        String url = controller.previewUrl(FILE_ID);
        assertTrue(url.startsWith(SERVER + "/onlinePreview?url="), "服务地址尾斜杠须归一，实际：" + url);
        String rawParam = url.substring((SERVER + "/onlinePreview?url=").length());
        String source = new String(Base64.getDecoder().decode(URLDecoder.decode(rawParam, StandardCharsets.UTF_8)),
                StandardCharsets.UTF_8);
        assertTrue(source.startsWith(SOURCE_BASE + "/common/previewSource?"), "源地址基址尾斜杠须归一，实际：" + source);
    }

    @Test
    void previewUrlRejectsUnauthorizedFileWithoutLeakingAddress() {
        readAccessDenied = true;
        assertThrows(NotAllowedException.class, () -> controller.previewUrl(FILE_ID));
        assertFalse(fileNameQueried, "无权访问时不应继续查询文件信息");
    }

    @Test
    void previewUrlRejectsWhenPreviewDisabled() {
        configs.remove(ConfigKey.FILE_PREVIEW_SERVER);
        assertThrows(ArgumentException.class, () -> controller.previewUrl(FILE_ID));
    }

    @Test
    void previewUrlRejectsMissingFile() {
        fileName = null;
        assertThrows(ArgumentException.class, () -> controller.previewUrl(FILE_ID));
    }

    @Test
    void previewSourceRejectsMissingFileBeforeEstablishingTenant() {
        compId = null;
        assertThrows(ArgumentException.class, () -> controller.previewSource(FILE_ID));
    }

    @Test
    void previewEndpointsCarryExpectedAuthAnnotations() throws NoSuchMethodException {
        var previewSource = CommonController.class.getMethod("previewSource", Long.class);
        var ipLimit = previewSource.getAnnotation(IpLimit.class);
        assertEquals(ConfigKey.FILE_PREVIEW_IP_LIMIT, ipLimit.value());
        assertTrue(ipLimit.strict(), "免密取流接口的IP限制必须为严格模式");
        assertTrue(previewSource.isAnnotationPresent(AuthIgnore.class));
        assertFalse(previewSource.isAnnotationPresent(AccessLogIgnore.class),
                "取流接口保留审计日志：免密入口的访问需可在日志中追溯");
        assertTrue(CommonController.class.getMethod("previewConfig").isAnnotationPresent(AuthIgnore.class));
        assertFalse(CommonController.class.getMethod("previewUrl", Long.class).isAnnotationPresent(AuthIgnore.class),
                "签发预览地址必须走登录与读权限校验");
    }

    @SuppressWarnings("unchecked")
    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }
}