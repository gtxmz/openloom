package com.openloom.core.service.impl.bizQuery;

import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 导出引用属性合成键钉子：拆键、一级字段资格、二级字段表头解析、表头列宽估算。
 * <p>纯逻辑用例，不启动 Solon 容器、不连库。</p>
 */
class BizExportRefAttrTest {

    /**
     * 构造普通字段
     *
     * @param key  字段键
     * @param name 字段名
     * @param type 字段类型
     * @return 字段实体
     */
    private static SysBizDataModelFieldEntity field(String key, String name, String type) {
        var field = new SysBizDataModelFieldEntity();
        field.setFieldKey(key);
        field.setName(name);
        field.setType(type);
        return field;
    }

    /**
     * 构造可展开的引用字段
     *
     * @param key        字段键
     * @param name       字段名
     * @param refModelId 被引用模型ID
     * @return 字段实体
     */
    private static SysBizDataModelFieldEntity refField(String key, String name, Long refModelId) {
        var field = field(key, name, BizDesignFieldConstants.FIELD_TYPE_OBJECT);
        field.setObjectSource(BizDesignFieldConstants.OBJECT_SOURCE_OTHER_MODULE);
        field.setRefModelId(refModelId);
        return field;
    }

    /**
     * 构造读时计算字段
     *
     * @param key  字段键
     * @param name 字段名
     * @return 字段实体
     */
    private static SysBizDataModelFieldEntity readTimeField(String key, String name) {
        var field = field(key, name, BizDesignFieldConstants.FIELD_TYPE_TEXT);
        field.setCalcEnabled(true);
        field.setCalcType("FORMULA");
        field.setCalcStorage("READ_TIME");
        return field;
    }

    @Test
    void splitRefAttrKeyBySeparator() {
        assertArrayEquals(new String[]{"person", "name"}, BizQueryService.splitRefAttrKey("person$name"));
        //缺一侧分隔符、无分隔符、空串都不是合成键
        assertNull(BizQueryService.splitRefAttrKey("person"));
        assertNull(BizQueryService.splitRefAttrKey("$name"));
        assertNull(BizQueryService.splitRefAttrKey("person$"));
        assertNull(BizQueryService.splitRefAttrKey(null));
        assertNull(BizQueryService.splitRefAttrKey(""));
    }

    @Test
    void refAttrSourceRequiresObjectOtherModuleWithRefModel() {
        assertTrue(BizQueryService.isRefAttrSource(refField("person", "人员", 100L)));
        //主模型引用（objectSource=main）不展开
        var mainRef = refField("person", "人员", 100L);
        mainRef.setObjectSource(BizDesignFieldConstants.OBJECT_SOURCE_MAIN);
        assertFalse(BizQueryService.isRefAttrSource(mainRef));
        //未配置被引用模型
        assertFalse(BizQueryService.isRefAttrSource(refField("person", "人员", null)));
        //隐藏的引用字段不可导出
        var hidden = refField("person", "人员", 100L);
        hidden.setHidden(true);
        assertFalse(BizQueryService.isRefAttrSource(hidden));
        //非 OBJECT 字段不是引用字段
        assertFalse(BizQueryService.isRefAttrSource(field("person", "人员", BizDesignFieldConstants.FIELD_TYPE_TEXT)));
        assertFalse(BizQueryService.isRefAttrSource(null));
    }

    @Test
    void refAttrSourceRejectsInternalColumns() {
        var internal = refField("create_ip", "创建IP", 100L);
        assertFalse(BizQueryService.isRefAttrSource(internal));
    }

    @Test
    void headerUsesRefAndTargetDisplayName() {
        var ref = refField("person", "人员", 100L);
        var attrs = List.of(field("name", "姓名", BizDesignFieldConstants.FIELD_TYPE_TEXT),
                field("code", "工号", BizDesignFieldConstants.FIELD_TYPE_TEXT));
        assertEquals("人员/姓名", BizQueryService.refAttrHeaderOf(ref, "name", attrs));
        assertEquals("人员/工号", BizQueryService.refAttrHeaderOf(ref, "code", attrs));
    }

    @Test
    void headerFallsBackToFieldKeyWhenNameMissing() {
        var ref = refField("person", "", 100L);
        var attrs = List.of(field("name", "", BizDesignFieldConstants.FIELD_TYPE_TEXT));
        assertEquals("person/name", BizQueryService.refAttrHeaderOf(ref, "name", attrs));
    }

    @Test
    void headerNullWhenTargetFieldUnusable() {
        var ref = refField("person", "人员", 100L);
        var objectAttr = field("dept", "部门", BizDesignFieldConstants.FIELD_TYPE_OBJECT);
        var hiddenAttr = field("idCard", "身份证", BizDesignFieldConstants.FIELD_TYPE_TEXT);
        hiddenAttr.setHidden(true);
        var attrs = List.of(objectAttr, hiddenAttr, readTimeField("age", "年龄"));

        //被引用模型的 OBJECT 字段不展开、隐藏列与读时计算字段没有可用值、字段不存在同样不可导出
        assertNull(BizQueryService.refAttrHeaderOf(ref, "dept", attrs));
        assertNull(BizQueryService.refAttrHeaderOf(ref, "idCard", attrs));
        assertNull(BizQueryService.refAttrHeaderOf(ref, "age", attrs));
        assertNull(BizQueryService.refAttrHeaderOf(ref, "missing", attrs));
    }

    @Test
    void columnWidthEstimatesByTitle() {
        //中文按 2 个字符计，另加左右留白 2 个字符
        assertEquals(6, BizQueryService.ExportMediaCellHandler.titleWidthUnits("姓名"));
        assertEquals(4, BizQueryService.ExportMediaCellHandler.titleWidthUnits("ab"));
        //空标题不占宽，超长标题截到上限
        assertEquals(0, BizQueryService.ExportMediaCellHandler.titleWidthUnits(""));
        assertEquals(BizQueryService.ExportMediaCellHandler.EXPORT_TITLE_MAX_UNITS,
                BizQueryService.ExportMediaCellHandler.titleWidthUnits("很".repeat(100)));
    }
}
