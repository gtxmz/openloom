package com.openloom.core.controller.dydatasource;

import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.service.impl.dydatasource.DynamicDataSourceClusterSync;
import org.junit.jupiter.api.Test;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 动态数据源节点内部接口契约：路径固定、POST、免登录且不记访问日志
 */
class DynamicDataSourceInternalControllerContractTest {
    @Test
    void internalControllerMappingsAndAnnotations() throws Exception {
        var mapping = DynamicDataSourceInternalController.class.getAnnotation(Mapping.class);
        assertNotNull(mapping);
        assertEquals("/internal/dyDataSource", mapping.value());
        assertNotNull(DynamicDataSourceInternalController.class.getAnnotation(Post.class));

        for (var entry : new String[][]{{"prepare", "/prepare"}, {"rollback", "/rollback"}}) {
            Method method = find(DynamicDataSourceInternalController.class, entry[0]);
            assertNotNull(method, entry[0]);
            assertEquals(entry[1], method.getAnnotation(Mapping.class).value());
            assertNotNull(method.getAnnotation(AuthIgnore.class), entry[0] + " 必须 @AuthIgnore");
            assertNotNull(method.getAnnotation(AccessLogIgnore.class), entry[0] + " 必须 @AccessLogIgnore");
        }
    }

    @Test
    void actionConstantsMatchPaths() {
        assertEquals("prepare", DynamicDataSourceClusterSync.ACTION_PREPARE);
        assertEquals("rollback", DynamicDataSourceClusterSync.ACTION_ROLLBACK);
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
