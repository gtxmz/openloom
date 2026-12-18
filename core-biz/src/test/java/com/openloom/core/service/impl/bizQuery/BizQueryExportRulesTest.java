package com.openloom.core.service.impl.bizQuery;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.HARD_MAX_ROWS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 导出规则钉子：能力判定（null=未声明放行）、导出列来源优先级（方案优先）、行数上限夹取、
 * 导出列白名单（存在 / 未隐藏 / 非读时计算 / 非内部列）。
 * <p>纯逻辑用例，不启动 Solon 容器。</p>
 */
class BizQueryExportRulesTest {

    /**
     * 构造模型字段
     *
     * @param key    字段键
     * @param hidden 是否隐藏
     * @return 字段实体
     */
    private static SysBizDataModelFieldEntity field(String key, boolean hidden) {
        var field = new SysBizDataModelFieldEntity();
        field.setFieldKey(key);
        field.setHidden(hidden);
        return field;
    }

    /**
     * 构造读时计算字段
     *
     * @param key 字段键
     * @return 字段实体
     */
    private static SysBizDataModelFieldEntity readTimeField(String key) {
        var field = new SysBizDataModelFieldEntity();
        field.setFieldKey(key);
        field.setHidden(false);
        field.setCalcEnabled(true);
        field.setCalcType("FORMULA");
        field.setCalcStorage("READ_TIME");
        return field;
    }

    @Test
    void capabilityNullMeansUnlimited() {
        //存量方案从未设置能力（null）时维持可用；空数组是「声明了但都不支持」，导出必须被拒
        assertTrue(BizQueryService.exportAllowed(null));
        assertFalse(BizQueryService.exportAllowed(List.of()));
        assertFalse(BizQueryService.exportAllowed(List.of("filter", "sort")));
        assertTrue(BizQueryService.exportAllowed(List.of("export")));
    }

    @Test
    void requestColumnsOverridePlanColumns() {
        //导出设置弹窗的勾选只对本次生效：请求列非空即以请求为准，方案列退化为默认值
        assertEquals("id,remark", BizQueryService.resolveExportColumns(List.of("code", "name"), "id,remark"));
    }

    @Test
    void emptyRequestColumnsFallBackToPlanColumns() {
        //请求未指定列时回退方案导出列，两者都为空则由表头解析兜底为全部可导出字段
        assertEquals("code,name", BizQueryService.resolveExportColumns(List.of("code", "name"), null));
        assertEquals("code,name", BizQueryService.resolveExportColumns(List.of("code", "name"), ""));
        assertNull(BizQueryService.resolveExportColumns(null, null));
    }

    @Test
    void exportLimitUsesPlanLimitWhenPlatformAndRequestAbsent() {
        assertEquals(500, BizQueryService.resolveExportLimit(null, 500, null));
        assertEquals(500, BizQueryService.resolveExportLimit(null, 500, 0));
    }

    @Test
    void exportLimitTakesSmallerOfPlatformPlanAndRequest() {
        assertEquals(200, BizQueryService.resolveExportLimit(300, 500, 200));
        assertEquals(300, BizQueryService.resolveExportLimit(300, 500, 2000));
        assertEquals(500, BizQueryService.resolveExportLimit(20000, 500, 2000));
    }

    @Test
    void exportLimitFallsBackToHardMaxAndClamps() {
        assertEquals(HARD_MAX_ROWS, BizQueryService.resolveExportLimit(null, null, null));
        assertEquals(HARD_MAX_ROWS, BizQueryService.resolveExportLimit(0, null, null));
        //平台配置可放大上限，不做 HARD_MAX_ROWS 夹取（方案级上限仍在保存时限制在 HARD_MAX_ROWS 内）
        assertEquals(HARD_MAX_ROWS * 2, BizQueryService.resolveExportLimit(HARD_MAX_ROWS * 2, null, null));
    }

    @Test
    void exportColumnsMustExistInModel() {
        var byKey = Map.of("code", field("code", false));
        var ex = assertThrows(ArgumentException.class,
                () -> BizQueryPlanService.normalizeExportColumns(List.of("missing"), byKey));
        assertTrue(ex.getMessage().contains("不在模型字段中"));
    }

    @Test
    void exportColumnsRejectHiddenAndReadTimeAndDeniedKeys() {
        var byKey = new HashMap<String, SysBizDataModelFieldEntity>();
        byKey.put("code", field("code", false));
        byKey.put("secret", field("secret", true));
        byKey.put("total", readTimeField("total"));

        assertTrue(assertThrows(ArgumentException.class,
                () -> BizQueryPlanService.normalizeExportColumns(List.of("secret"), byKey)).getMessage().contains("已隐藏"));
        assertTrue(assertThrows(ArgumentException.class,
                () -> BizQueryPlanService.normalizeExportColumns(List.of("total"), byKey)).getMessage().contains("读时计算"));
        //内部状态列即使存在于模型字段中也拒绝，避免配置了却在导出阶段被静默跳过
        assertTrue(assertThrows(ArgumentException.class,
                () -> BizQueryPlanService.normalizeExportColumns(List.of("create_ip"), byKey)).getMessage().contains("内部列"));
    }

    @Test
    void exportColumnsAreDistinct() {
        var byKey = Map.of("code", field("code", false), "name", field("name", false));
        assertEquals(List.of("code", "name"),
                BizQueryPlanService.normalizeExportColumns(List.of("code", "name", "code"), byKey));
    }
}
