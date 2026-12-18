package com.openloom.core.domain.bizQuery;

import lombok.Data;

/**
 * 按标识批量取数的解析状态：引用字段属性据此显示「正常 / 不可用」并给出原因。
 * <p>未配置按标识方案或方案为模型直查时视为正常（平台存储直查）；方案指向脚本但没有可用生效版本时不可用。</p>
 */
@Data
public class BizQueryByIdsStatusDTO {
    /**
     * 是否可用（false 时引用方保存应被拒绝）
     */
    private Boolean available;
    /**
     * 命中的按标识方案ID（未配置时为空）
     */
    private Long planId;
    /**
     * 方案名称
     */
    private String planName;
    /**
     * 取数方式：MODEL/SCRIPT
     */
    private String mode;
    /**
     * 状态说明（用于界面提示，正常时也给出取数口径）
     */
    private String reason;
}
