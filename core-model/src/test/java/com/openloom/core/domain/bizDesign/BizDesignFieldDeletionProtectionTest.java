package com.openloom.core.domain.bizDesign;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 字段删除保护口径测试：基础内置字段与当前已勾选表类型的模板字段不可删除；
 * 模板字段在对应表类型取消勾选后释放删除；其他来源的内置字段（如历史 compId 行）不随表类型释放，仍受保护。
 *
 * <p>背景：数据模型修改表类型时后端只补种不清理，历史模板字段行保留 builtIn 标记。
 * 删除保护若继续以持久化 builtIn 为永久依据，会出现「取消资源表类型后 res_id 前端可删、后端拒绝」的口径分叉。</p>
 */
class BizDesignFieldDeletionProtectionTest {

    /**
     * 资源模板字段 res_id：勾选 RESOURCE 时保护，取消勾选后放行
     */
    @Test
    void resIdReleasedAfterResourceTypeRemoved() {
        assertTrue(BizDesignFieldConstants.isFieldDeletionProtected("res_id", true,
                List.of("BASE_ENTITY", "RESOURCE")), "勾选资源时 res_id 不可删除");
        assertFalse(BizDesignFieldConstants.isFieldDeletionProtected("res_id", true,
                List.of("BASE_ENTITY")), "取消资源后 res_id 应放行删除");
    }

    /**
     * 树型模板字段：取消 TREE 后全部释放删除，id 仍命中基础内置字段保护
     */
    @Test
    void treeFieldsReleasedAfterTreeTypeRemoved() {
        var active = List.of("BASE_ENTITY", "TREE");
        var removed = List.of("BASE_ENTITY");
        for (var fieldKey : List.of("name", "parent_id", "sort", "ancestors", "enable")) {
            assertTrue(BizDesignFieldConstants.isFieldDeletionProtected(fieldKey, true, active),
                    fieldKey + " 勾选树型时不可删除");
            assertFalse(BizDesignFieldConstants.isFieldDeletionProtected(fieldKey, true, removed),
                    fieldKey + " 取消树型后应放行删除");
        }
        assertTrue(BizDesignFieldConstants.isFieldDeletionProtected("id", true, removed),
                "id 属基础内置字段，不受表类型影响");
    }

    /**
     * version：虽属 VERSION 模板，但同时在基础内置字段全集内，取消 VERSION 后仍不可删除
     */
    @Test
    void versionAlwaysProtectedByBasicKeys() {
        assertTrue(BizDesignFieldConstants.isFieldDeletionProtected("version", true, List.of()));
        assertTrue(BizDesignFieldConstants.isFieldDeletionProtected("version", true, null));
    }

    /**
     * 历史 compId 行：builtIn 为 true 但不属于任何表类型模板，不随表类型释放，仍受保护
     */
    @Test
    void builtinFieldOutsideTemplatesStaysProtected() {
        assertTrue(BizDesignFieldConstants.isFieldDeletionProtected("compId", true, List.of("BASE_ENTITY")));
        assertTrue(BizDesignFieldConstants.isFieldDeletionProtected("compId", true, null));
    }

    /**
     * 普通字段：非内置且不在模板内，始终可删
     */
    @Test
    void ordinaryFieldAlwaysDeletable() {
        assertFalse(BizDesignFieldConstants.isFieldDeletionProtected("custom_field", false,
                List.of("BASE_ENTITY", "RESOURCE")));
        assertFalse(BizDesignFieldConstants.isFieldDeletionProtected("custom_field", false, null));
    }

    /**
     * 边界：tableTypes 为 null 视为未勾选任何类型（模板字段按 builtIn 归属释放）；
     * 未知表类型不抛异常；fieldKey 为 null 时按 builtIn 兜底
     */
    @Test
    void nullAndUnknownInputsAreTolerated() {
        assertFalse(BizDesignFieldConstants.isFieldDeletionProtected("res_id", true, null));
        assertFalse(BizDesignFieldConstants.isFieldDeletionProtected("name", true, null),
                "tableTypes 为 null 时模板字段按未勾选释放");
        assertFalse(BizDesignFieldConstants.isFieldDeletionProtected("unknown_field", false,
                List.of("UNKNOWN_TYPE")));
        assertTrue(BizDesignFieldConstants.isFieldDeletionProtected(null, true, List.of("BASE_ENTITY")));
        assertFalse(BizDesignFieldConstants.isFieldDeletionProtected(null, false, List.of("BASE_ENTITY")));
    }
}
