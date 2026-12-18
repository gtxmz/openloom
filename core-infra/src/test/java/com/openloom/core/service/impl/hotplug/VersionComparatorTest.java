package com.openloom.core.service.impl.hotplug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件版本比较测试：合法性、主三段数值比较、无后缀优先与后缀字典序。
 */
class VersionComparatorTest {

    @Test
    void validVersions() {
        assertTrue(VersionComparator.isValid("1.0.0"));
        assertTrue(VersionComparator.isValid("0.0.1"));
        assertTrue(VersionComparator.isValid("12.34.56"));
        assertTrue(VersionComparator.isValid("1.0.0-beta1"));
        assertTrue(VersionComparator.isValid("1.0.0-beta.1"));
        assertTrue(VersionComparator.isValid("1.0.0-rc-1"));
    }

    @Test
    void invalidVersions() {
        assertFalse(VersionComparator.isValid(null));
        assertFalse(VersionComparator.isValid(""));
        assertFalse(VersionComparator.isValid("1.0"));
        assertFalse(VersionComparator.isValid("1.0.0.0"));
        assertFalse(VersionComparator.isValid("v1.0.0"));
        assertFalse(VersionComparator.isValid("1.0.0-"));
        assertFalse(VersionComparator.isValid("1.0.0-beta_1"));
        assertFalse(VersionComparator.isValid("1234567.0.0"));
    }

    @Test
    void compareMajorMinorPatchNumerically() {
        assertTrue(VersionComparator.compare("1.0.1", "1.0.0") > 0);
        assertTrue(VersionComparator.compare("1.1.0", "1.0.9") > 0);
        assertTrue(VersionComparator.compare("2.0.0", "1.99.99") > 0);
        assertTrue(VersionComparator.compare("10.0.0", "9.0.0") > 0);
        assertEquals(0, VersionComparator.compare("1.2.3", "1.2.3"));
    }

    @Test
    void compareQualifierRules() {
        assertTrue(VersionComparator.compare("1.0.0", "1.0.0-beta") > 0, "无后缀应高于有后缀");
        assertTrue(VersionComparator.compare("1.0.0-beta1", "1.0.0-beta2") < 0, "同形式后缀按字典序");
        assertTrue(VersionComparator.compare("1.0.0-rc", "1.0.0-beta") > 0);
        assertEquals(0, VersionComparator.compare("1.0.0-beta", "1.0.0-beta"));
        assertTrue(VersionComparator.compare("1.0.1-alpha", "1.0.0") > 0, "主版本更高时后缀不影响");
    }

    @Test
    void compareRejectsIllegalVersion() {
        assertThrows(IllegalArgumentException.class, () -> VersionComparator.compare("1.0", "1.0.0"));
        assertThrows(IllegalArgumentException.class, () -> VersionComparator.compare("1.0.0", null));
    }
}
