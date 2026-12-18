package com.openloom.core.script;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 脚本类访问沙箱测试：类引用白名单已取消，本类仅钉住"空名拒绝、其余放行"的基线行为。
 */
class ScriptSandboxTest {

    @Test
    void allowsAllNonEmptyClassReferences() {
        assertTrue(ScriptSandbox.isAllowed("java.lang.String"));
        assertTrue(ScriptSandbox.isAllowed("java.io.File"));
        assertTrue(ScriptSandbox.isAllowed("java.net.Socket"));
        assertTrue(ScriptSandbox.isAllowed("java.lang.Thread"));
        assertTrue(ScriptSandbox.isAllowed("com.openloom.core.service.impl.http.HttpSupport"));
    }

    @Test
    void deniesEmptyOrNullClassReference() {
        assertFalse(ScriptSandbox.isAllowed(null));
        assertFalse(ScriptSandbox.isAllowed(""));
    }

    @Test
    void checkImportLineAllowsAnyImport() {
        assertDoesNotThrow(() -> ScriptSandbox.checkImportLine("import java.io.File;"));
        assertDoesNotThrow(() -> ScriptSandbox.checkImportLine("import java.io.*;"));
        assertDoesNotThrow(() -> ScriptSandbox.checkImportLine("import java.util.concurrent.*;"));
        assertDoesNotThrow(() -> ScriptSandbox.checkImportLine("import static java.lang.System.exit;"));
        assertDoesNotThrow(() -> ScriptSandbox.checkImportLine("import com.openloom.core.service.impl.http.HttpSupport;"));

        //非 import 行忽略
        assertDoesNotThrow(() -> ScriptSandbox.checkImportLine("var a = 1;"));
        assertDoesNotThrow(() -> ScriptSandbox.checkImportLine(null));
    }
}
