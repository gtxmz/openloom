package com.openloom.core.controller.log;

import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.annotation.auth.SuperAdmin;
import org.junit.jupiter.api.Test;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 进程日志导出接口契约：仅超管、下载 GET、内部拉流免登录且不记访问日志
 */
class LogExportControllerContractTest {
    @Test
    void exportControllerOnlySuperAdminAndDownloadIsGet() throws Exception {
        var mapping = LogExportController.class.getAnnotation(Mapping.class);
        assertNotNull(mapping);
        assertEquals("/log/export", mapping.value());
        assertNotNull(LogExportController.class.getAnnotation(Post.class));
        var allowed = List.of("info", "start", "current", "history", "download");
        for (var name : allowed) {
            Method method = find(LogExportController.class, name);
            assertNotNull(method.getAnnotation(SuperAdmin.class), name + " 必须是 @SuperAdmin");
            assertNotNull(method.getAnnotation(AccessLogIgnore.class), name + " 应忽略访问日志");
        }
        assertNotNull(find(LogExportController.class, "download").getAnnotation(Get.class));
        assertEquals("/download", find(LogExportController.class, "download").getAnnotation(Mapping.class).value());
    }

    @Test
    void internalControllerStreamIsGetAndAuthIgnored() throws Exception {
        var mapping = LogExportInternalController.class.getAnnotation(Mapping.class);
        assertNotNull(mapping);
        assertEquals("/internal/logExport", mapping.value());
        Method stream = find(LogExportInternalController.class, "stream");
        assertNotNull(stream.getAnnotation(Get.class));
        assertNotNull(stream.getAnnotation(AuthIgnore.class));
        assertNotNull(stream.getAnnotation(AccessLogIgnore.class));
        assertEquals("/stream", stream.getAnnotation(Mapping.class).value());
    }

    private static Method find(Class<?> type, String name) {
        for (var method : type.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                return method;
            }
        }
        return null;
    }
}
