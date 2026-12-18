package com.openloom.core.domain.bizCalc;

import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;

/**
 * 运行期计算字段定义（由字段行解析而来，供依赖排序与执行器使用）。
 *
 * @param fieldKey  字段键
 * @param name      字段名称（报错定位用）
 * @param type      字段数据类型
 * @param calcType  计算方式（FORMULA/LOOKUP/EXTERNAL/SCRIPT）
 * @param storage   计算存储（MATERIALIZED/READ_TIME）
 * @param scale     结果小数位（字段 scale）
 * @param config    计算配置
 */
public record BizCalcFieldDef(String fieldKey, String name, String type, String calcType,
                              String storage, Integer scale, BizCalcConfig config) {

    /**
     * 是否为读时计算（C3）
     *
     * @return true=读时展示，不落库
     */
    public boolean readTime() {
        return "READ_TIME".equalsIgnoreCase(storage);
    }

    /**
     * 从字段行解析计算定义
     *
     * @param field 字段行
     * @param config 已解析配置
     * @return 计算字段定义
     */
    public static BizCalcFieldDef of(SysBizDataModelFieldEntity field, BizCalcConfig config) {
        return new BizCalcFieldDef(field.getFieldKey(), field.getName(), field.getType(),
                field.getCalcType(), field.getCalcStorage(), field.getScale(), config);
    }
}
