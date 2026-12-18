package com.openloom.core.domain.bizData;

import lombok.Data;

import java.util.Map;

/**
 * 子流程数据映射同步参数：重同步（子←父）与输出回写（父←子）共用，方向由 target/source 决定
 */
@Data
public class BizChildDataSyncDTO {
    /**
     * 目标主表模型ID（重同步=子主表 / 回写=父主表）
     */
    private Long targetModelId;
    /**
     * 目标数据ID
     */
    private Long targetDataId;
    /**
     * 源主表模型ID
     */
    private Long sourceModelId;
    /**
     * 源数据ID
     */
    private Long sourceDataId;
    /**
     * 映射：目标侧寻址键→源侧寻址键（子表列=子模型code$字段key）
     */
    private Map<String, String> mapping;
    /**
     * 操作人用户ID（目标行更新人审计列；系统链路可为空）
     */
    private Long operatorId;
}
