package com.openloom.core.service.impl.schema;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.schema.DynamicTableFacade;

/**
 * 缺列比对口径的防漂移钉子。
 * <p>背景：模型表状态接口 isModelTableOutdated 曾误用有写副作用的 syncColumns 做"缺列判断"，
 * 导致前端红点刷新悄悄执行 ALTER TABLE ADD COLUMN——用户改名字段的历史列名被静默补进物理表，
 * 随后同步按最终态 diff 如实报"已删除的列"，与用户认知冲突。现状态接口只读化，
 * 补列（syncColumns）与状态检查（missingColumns）共用 missingOf 的比对结果，
 * 本测试钉住该比对口径：不区分大小写命中、按声明顺序报缺、全命中返回空。</p>
 */
class MissingColumnsTest {

    /**
     * 已有列名与定义大小写不一致时按命中处理，缺失列按全集声明顺序输出
     */
    @Test
    void caseInsensitiveHitAndMissingInDeclarationOrder() {
        var existing = Set.of("ID", "NAME");
        var columns = List.of(
                DynamicColumn.of("id", DynamicColumnKind.ID),
                DynamicColumn.of("name", DynamicColumnKind.STRING),
                DynamicColumn.of("age", DynamicColumnKind.INT));
        var missing = DynamicTableFacade.missingOf(existing, columns);
        assertEquals(List.of("age"), missing.stream().map(DynamicColumn::getName).toList());
    }

    /**
     * 全部命中（含大小写差异）时返回空列表
     */
    @Test
    void allPresentReturnsEmpty() {
        var existing = Set.of("id", "name");
        var columns = List.of(
                DynamicColumn.of("ID", DynamicColumnKind.ID),
                DynamicColumn.of("name", DynamicColumnKind.STRING));
        assertTrue(DynamicTableFacade.missingOf(existing, columns).isEmpty());
    }
}
