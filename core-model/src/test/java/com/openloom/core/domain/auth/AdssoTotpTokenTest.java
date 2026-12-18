package com.openloom.core.domain.auth;

import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import com.openloom.core.service.cache.ICacheService;

/**
 * adSSO 免密登录待验证凭证（缓存值）的 JSON 序列化往返测试。
 *
 * <p>凭证经 ICacheService 以 JSON 形态缓存、跨匿名请求读取，
 * 须验证 compId 的 Long 类型保真（大值不截断、小值不退化为Integer）与 userName 原样往返。</p>
 */
class AdssoTotpTokenTest {

    @Test
    void jsonRoundTripKeepsLargeCompId() {
        // 超出int范围的大值租户ID：序列化往返后必须原样保真
        var credential = new AdssoTotpToken();
        credential.setCompId(1234567890123456789L);
        credential.setUserName("zhangsan");
        AdssoTotpToken back = JsonUtils.deserialize(JsonUtils.serialize(credential), AdssoTotpToken.class);
        assertEquals(1234567890123456789L, back.getCompId().longValue());
        assertEquals("zhangsan", back.getUserName());
    }

    @Test
    void smallCompIdStillDeserializesAsLong() {
        // 小数值租户ID：反序列化仍须落回 Long 字段（若被数值推断成Integer将抛类型异常）
        var credential = new AdssoTotpToken();
        credential.setCompId(1L);
        credential.setUserName("lisi");
        AdssoTotpToken back = JsonUtils.deserialize(JsonUtils.serialize(credential), AdssoTotpToken.class);
        assertEquals(1L, back.getCompId().longValue());
        assertEquals("lisi", back.getUserName());
    }
}
