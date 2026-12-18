package com.openloom.core.service.impl.bizData;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.bizDesign.EncryptType;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;

/**
 * 加密列查询守卫测试：搜索列守卫（{@link BizDataService#assertSearchAllowed}）与排序守卫
 * （{@link BizDataService#assertSortAllowed}）。
 *
 * <p>钉住已拍板口径：AES 方式一律禁用全部搜索条件（含等值/包含/为空/不为空）与排序，仅做加密读写，
 * 行为恒定不随 open-loom.aes.mode（ECB/GCM）变化；Token 与非加密列放行搜索（Token 另有算子收口，
 * 在 {@code applyFilters} 内），排序对两种加密方式同禁。两处都是纯断言逻辑，语义必须在不连库的情况下钉死。</p>
 */
class BizDataFilterGuardTest {

    /**
     * AES 加密列出现任何搜索条件都报错，报错含字段名、拦截原因与替代方式指引
     */
    @Test
    void assertSearchAllowedBlocksAesWithHintMessage() {
        var failure = assertThrows(ArgumentException.class,
                () -> BizDataFilterSupport.assertSearchAllowed(EncryptType.AES, "secret"));
        assertTrue(failure.getMessage().contains("AES 加密字段[secret]"), "报错须含字段名：" + failure.getMessage());
        assertTrue(failure.getMessage().contains("不支持搜索条件"), "报错须含拦截原因：" + failure.getMessage());
        assertTrue(failure.getMessage().contains("Token"), "报错须给出替代方式指引：" + failure.getMessage());
    }

    /**
     * Token/非加密（NONE/null）列放行搜索守卫（Token 的算子收口在守卫之外另行处理）
     */
    @Test
    void assertSearchAllowedPassesTokenAndNoneAndNull() {
        assertDoesNotThrow(() -> BizDataFilterSupport.assertSearchAllowed(EncryptType.TOKEN, "secret"));
        assertDoesNotThrow(() -> BizDataFilterSupport.assertSearchAllowed(EncryptType.NONE, "plain"));
        assertDoesNotThrow(() -> BizDataFilterSupport.assertSearchAllowed(null, "plain"));
    }

    /**
     * 排序守卫对两种加密方式同禁（密文序无意义）：AES/Token 报错且含字段名
     */
    @Test
    void assertSortAllowedBlocksBothEncryptTypes() {
        var types = new LinkedHashMap<String, EncryptType>();
        types.put("aesCol", EncryptType.AES);
        types.put("tokenCol", EncryptType.TOKEN);
        var aesFailure = assertThrows(ArgumentException.class, () -> BizDataFilterSupport.assertSortAllowed(types, "aesCol"));
        assertTrue(aesFailure.getMessage().contains("加密字段[aesCol]不支持排序"), "报错须含字段名：" + aesFailure.getMessage());
        var tokenFailure = assertThrows(ArgumentException.class, () -> BizDataFilterSupport.assertSortAllowed(types, "tokenCol"));
        assertTrue(tokenFailure.getMessage().contains("加密字段[tokenCol]不支持排序"), "报错须含字段名：" + tokenFailure.getMessage());
    }

    /**
     * 排序守卫放行未加密列（字典中存在加密列不影响其他列，空字典全部放行）
     */
    @Test
    void assertSortAllowedPassesUnencryptedColumns() {
        var types = new LinkedHashMap<String, EncryptType>();
        types.put("aesCol", EncryptType.AES);
        assertDoesNotThrow(() -> BizDataFilterSupport.assertSortAllowed(types, "plainCol"));
        assertDoesNotThrow(() -> BizDataFilterSupport.assertSortAllowed(Map.of(), "plainCol"));
    }

}
