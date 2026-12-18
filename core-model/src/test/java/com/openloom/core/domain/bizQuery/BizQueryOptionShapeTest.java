package com.openloom.core.domain.bizQuery;

import org.junit.jupiter.api.Test;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_FULL;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_LAZY;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_PAGED;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.OPTION_FORMAT_FLAT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.OPTION_FORMAT_TREE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 选项形状判定钉子：钉住「空值缺省与运行期一致」「合法组合矩阵」与「关键字能力只对分页强制」。
 * <p>保存校验与运行期取数共用本类，两处口径一旦漂移会出现"存得进去但取不到"的错配，故矩阵逐项固定。</p>
 */
class BizQueryOptionShapeTest {
    @Test
    void formatOfDefaultsToFlat() {
        assertEquals(OPTION_FORMAT_FLAT, BizQueryOptionShape.formatOf(null));
        assertEquals(OPTION_FORMAT_FLAT, BizQueryOptionShape.formatOf(""));
        assertEquals(OPTION_FORMAT_FLAT, BizQueryOptionShape.formatOf("UNKNOWN"));
        assertEquals(OPTION_FORMAT_FLAT, BizQueryOptionShape.formatOf(OPTION_FORMAT_FLAT));
        assertEquals(OPTION_FORMAT_TREE, BizQueryOptionShape.formatOf(OPTION_FORMAT_TREE));
    }

    @Test
    void loadModeOfDefaultsToPaged() {
        assertEquals(LOAD_MODE_PAGED, BizQueryOptionShape.loadModeOf(null));
        assertEquals(LOAD_MODE_PAGED, BizQueryOptionShape.loadModeOf(""));
        assertEquals(LOAD_MODE_PAGED, BizQueryOptionShape.loadModeOf("UNKNOWN"));
        assertEquals(LOAD_MODE_FULL, BizQueryOptionShape.loadModeOf(LOAD_MODE_FULL));
        assertEquals(LOAD_MODE_LAZY, BizQueryOptionShape.loadModeOf(LOAD_MODE_LAZY));
    }

    @Test
    void validCombinationsAccepted() {
        assertTrue(BizQueryOptionShape.isValid(OPTION_FORMAT_FLAT, LOAD_MODE_PAGED));
        assertTrue(BizQueryOptionShape.isValid(OPTION_FORMAT_FLAT, LOAD_MODE_FULL));
        assertTrue(BizQueryOptionShape.isValid(OPTION_FORMAT_TREE, LOAD_MODE_FULL));
        assertTrue(BizQueryOptionShape.isValid(OPTION_FORMAT_TREE, LOAD_MODE_LAZY));
    }

    @Test
    void invalidCombinationsRejected() {
        //平面数据没有逐级语义，层级数据没有按页切树语义
        assertFalse(BizQueryOptionShape.isValid(OPTION_FORMAT_FLAT, LOAD_MODE_LAZY));
        assertFalse(BizQueryOptionShape.isValid(OPTION_FORMAT_TREE, LOAD_MODE_PAGED));
        assertFalse(BizQueryOptionShape.isValid("UNKNOWN", LOAD_MODE_PAGED));
        assertFalse(BizQueryOptionShape.isValid(OPTION_FORMAT_FLAT, "UNKNOWN"));
    }

    @Test
    void keywordRequiredOnlyForPaged() {
        assertTrue(BizQueryOptionShape.keywordRequired(LOAD_MODE_PAGED));
        assertFalse(BizQueryOptionShape.keywordRequired(LOAD_MODE_FULL));
        assertFalse(BizQueryOptionShape.keywordRequired(LOAD_MODE_LAZY));
    }

    @Test
    void emptyKeywordAllowedUnlessPaged() {
        assertFalse(BizQueryOptionShape.allowsEmptyKeyword(LOAD_MODE_PAGED));
        assertTrue(BizQueryOptionShape.allowsEmptyKeyword(LOAD_MODE_FULL));
        assertTrue(BizQueryOptionShape.allowsEmptyKeyword(LOAD_MODE_LAZY));
    }
}
