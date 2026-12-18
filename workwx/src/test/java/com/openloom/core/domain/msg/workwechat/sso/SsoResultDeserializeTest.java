package com.openloom.core.domain.msg.workwechat.sso;

import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 企业微信单点登录用户信息反序列化测试。
 *
 * <p>钉住企微 JSON 首字母大写的 UserId/DeviceId 到 SsoResult 的字段映射——
 * 该映射是单点登录以 UserId 换系统账号的前提，映射失败会静默得到null用户。</p>
 */
class SsoResultDeserializeTest {
    @Test
    void deserializeSuccessResponse() {
        var json = "{\"errcode\":0,\"errmsg\":\"ok\",\"UserId\":\"zhangsan\",\"DeviceId\":\"dev1\"}";
        SsoResult result = JsonUtils.deserialize(json, SsoResult.class);
        assertNotNull(result);
        assertEquals(0, result.getErrcode().intValue());
        assertEquals("ok", result.getErrmsg());
        assertEquals("zhangsan", result.getUserId());
        assertEquals("dev1", result.getDeviceId());
    }

    @Test
    void deserializeTokenExpiredResponse() {
        var json = "{\"errcode\":42001,\"errmsg\":\"access_token expired\"}";
        SsoResult result = JsonUtils.deserialize(json, SsoResult.class);
        assertNotNull(result);
        assertEquals(42001, result.getErrcode().intValue());
        assertEquals("access_token expired", result.getErrmsg());
        assertNull(result.getUserId());
    }

    @Test
    void deserializeIgnoresUnknownFields() {
        // 非企业成员等场景企微会额外返回OpenId等字段，解析不应报错
        var json = "{\"errcode\":0,\"errmsg\":\"ok\",\"UserId\":\"zhangsan\",\"OpenId\":\"o123\"}";
        SsoResult result = JsonUtils.deserialize(json, SsoResult.class);
        assertNotNull(result);
        assertEquals("zhangsan", result.getUserId());
    }
}
