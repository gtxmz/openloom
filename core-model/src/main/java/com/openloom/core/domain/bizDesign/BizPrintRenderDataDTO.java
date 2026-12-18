package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 打印渲染数据 DTO
 * <p>运行时按打印模板 + 业务数据ID组装，供前端 PrintRenderer 渲染预览与打印。
 * 主表行数据中，子表明细以其模型 code 为键嵌入（与 {@code BizDataService#getDetail} 口径一致）。</p>
 *
 */
@Data
public class BizPrintRenderDataDTO {
    /**
     * 打印模板ID
     */
    private Long templateId;
    /**
     * 模板内容（Univer Workbook JSON）
     */
    private String template;
    /**
     * 模板关联的数据模型ID（主表）
     */
    private Long modelId;
    /**
     * 主表行数据（子表明细以子模型 code 为键嵌入：{@code data[subModelCode] = List<Map>}）
     */
    private Map<String, Object> data;
    /**
     * 子模型编码列表（用于明细行扩展时定位子表数据）
     */
    private List<String> subModelCodes;
    /**
     * 纸张尺寸（A4/A5/B5/自定义）
     */
    private String paperSize;
    /**
     * 纸张方向（portrait/landscape）
     */
    private String orientation;
    /**
     * 页边距配置JSON（{top,right,bottom,left}，单位mm）
     */
    private String margins;
}
