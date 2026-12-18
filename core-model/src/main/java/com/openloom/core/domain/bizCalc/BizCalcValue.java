package com.openloom.core.domain.bizCalc;

import lombok.Data;

/**
 * 字段计算单项结果（试算、重算与写路径共用）。
 */
@Data
public class BizCalcValue {
    /**
     * 字段键
     */
    private String fieldKey;
    /**
     * 字段名称
     */
    private String name;
    /**
     * 计算状态：SUCCESS/FAILED
     */
    private String status;
    /**
     * 计算结果（按字段类型归一化后的值）
     */
    private Object value;
    /**
     * 数据来源摘要（如关联行ID、接口编码、脚本ID+版本、公式表达式）
     */
    private String source;
    /**
     * 失败原因（成功时为空）
     */
    private String message;
    /**
     * 耗时（毫秒）
     */
    private Integer costMs;

    /**
     * 组装成功结果
     *
     * @param def    计算字段定义
     * @param value  计算结果
     * @param source 数据来源摘要
     * @param costMs 耗时
     * @return 结果项
     */
    public static BizCalcValue success(BizCalcFieldDef def, Object value, String source, long costMs) {
        var item = new BizCalcValue();
        item.setFieldKey(def.fieldKey());
        item.setName(def.name());
        item.setStatus("SUCCESS");
        item.setValue(value);
        item.setSource(source);
        item.setCostMs((int) costMs);
        return item;
    }

    /**
     * 组装失败结果
     *
     * @param def     计算字段定义
     * @param message 失败原因
     * @param costMs  耗时
     * @return 结果项
     */
    public static BizCalcValue failed(BizCalcFieldDef def, String message, long costMs) {
        var item = new BizCalcValue();
        item.setFieldKey(def.fieldKey());
        item.setName(def.name());
        item.setStatus("FAILED");
        item.setMessage(message);
        item.setCostMs((int) costMs);
        return item;
    }
}
