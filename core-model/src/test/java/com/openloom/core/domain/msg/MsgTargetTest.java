package com.openloom.core.domain.msg;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通用消息接收者测试。
 *
 * <p>钉住的是形状约定：null 集合归一为空集合（避免实现层到处判空）、工厂产出与 isEmpty 判定一致。</p>
 */
class MsgTargetTest {

    @Test
    void normalizesNullCollections() {
        var target = new MsgTarget(null, null, null, false);
        assertEquals(List.of(), target.accounts());
        assertEquals(List.of(), target.departments());
        assertEquals(List.of(), target.tags());
        assertTrue(target.isEmpty());
    }

    @Test
    void usersFactoryKeepsAccounts() {
        var target = MsgTarget.users(List.of("u1", "u2"));
        assertFalse(target.toAll());
        assertFalse(target.isEmpty());
        assertEquals(List.of("u1", "u2"), target.accounts());
    }

    @Test
    void varargsUsersFactory() {
        var target = MsgTarget.users("u1");
        assertEquals(List.of("u1"), target.accounts());
    }

    @Test
    void allFactoryIsNotEmpty() {
        var target = MsgTarget.all();
        assertTrue(target.toAll());
        assertFalse(target.isEmpty());
    }

    @Test
    void collectionsAreImmutable() {
        var target = MsgTarget.users(List.of("u1"));
        assertThrows(UnsupportedOperationException.class, () -> target.accounts().add("u2"));
    }
}
