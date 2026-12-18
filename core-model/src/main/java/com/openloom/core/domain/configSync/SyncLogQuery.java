package com.openloom.core.domain.configSync;

import com.openloom.core.kernel.common.PageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.util.List;

/**
 * 配置同步记录分页查询：动作、结果、关键字与记录时间范围，全部为空表示不限。
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class SyncLogQuery extends PageInfo {
    /**
     * 动作类型（见 {@link SyncLogAction} 的枚举名，空不限）
     */
    private String action;
    /**
     * 是否成功（空不限）
     */
    private Boolean success;
    /**
     * 关键字（模糊匹配发起人、认证账号、来源环境、目标环境）
     */
    private String keyword;
    /**
     * 记录时间范围（yyyy-MM-dd 两元素数组，按同步记录创建时间筛选，空不限）
     */
    private List<LocalDate> dateRange;
}
