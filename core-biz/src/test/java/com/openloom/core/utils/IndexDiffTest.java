package com.openloom.core.utils;

import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexDiff;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 索引比对结果的三段结构测试。
 *
 * <p>核心是钉住 {@code unverifiedSqls} 的<b>位置</b>：它刻意排在已核对的 {@code sqls} 与 {@code messages} 之间，
 * 这样「顺手把新分量追加到末尾」的改动会让现有构造点编译失败。两类 SQL 一旦能被合并进同一个清单，
 * 读不到数据库索引现状时生成的语句就会伪装成「已确认缺少的索引」被管理员一键执行。</p>
 */
class IndexDiffTest {

    @Test
    void emptyHasThreeEmptyLists() {
        var diff = IndexDiff.empty();
        assertTrue(diff.sqls().isEmpty());
        assertTrue(diff.unverifiedSqls().isEmpty());
        assertTrue(diff.messages().isEmpty());
        assertFalse(diff.hasUnverified());
    }

    @Test
    void componentOrderIsVerifiedThenUnverifiedThenMessages() {
        var diff = new IndexDiff(List.of("verified"), List.of("unverified"), List.of("message"));
        assertEquals(List.of("verified"), diff.sqls());
        assertEquals(List.of("unverified"), diff.unverifiedSqls());
        assertEquals(List.of("message"), diff.messages());
    }

    @Test
    void hasUnverifiedLooksOnlyAtTheMiddleComponent() {
        //两类 SQL 的区分完全依赖分量位置：调用方无法用第一个分量表达「未核对」
        assertFalse(new IndexDiff(List.of("create index uk_x on t(a)"), List.of(), List.of()).hasUnverified());
        assertTrue(new IndexDiff(List.of(), List.of("create index uk_x on t(a)"), List.of()).hasUnverified());
        //比对跳过时已核对清单必为空，否则前端无从判断某条 SQL 属于哪一类
        var skipped = new IndexDiff(List.of(), List.of("create index uk_x on t(a)"), List.of("索引比对跳过"));
        assertTrue(skipped.sqls().isEmpty());
        assertTrue(skipped.hasUnverified());
    }
}
