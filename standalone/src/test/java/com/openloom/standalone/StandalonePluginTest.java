package com.openloom.standalone;

import org.junit.jupiter.api.Test;
import org.noear.solon.core.AppContext;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * standalone 插件启动前必须确认 core 已就绪：marker 缺失即启动失败。
 */
class StandalonePluginTest {

    @Test
    void failsWhenCoreMarkerMissing() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new StandalonePlugin().start(new AppContext()));
        assertTrue(error.getMessage().contains("CorePluginStarted 未注册"), error.getMessage());
    }
}
