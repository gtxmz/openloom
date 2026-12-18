package com.openloom.core.domain.perm;

import com.openloom.core.kernel.common.PageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 业务数据权限双向查询参数（人员→业务与业务→人员共用，userId 与 businessId/moduleId 按方向二选一）
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class BizPermQuery extends PageInfo {
    /**
     * 用户ID（人员→业务方向筛选，空=全部人员）
     */
    private Long userId;
    /**
     * 业务ID（业务→人员方向筛选）
     */
    private Long businessId;
    /**
     * 模块ID（业务→人员方向筛选，查该模块下的业务；与 businessId 二选一，都空=全部业务）
     */
    private Long moduleId;
    /**
     * 权限点类型（业务→人员方向精确筛选，取值 page/get/start/flowEdit/delete；空=不限）
     */
    private String permType;
    /**
     * 账号（模糊筛选）
     */
    private String account;
    /**
     * 姓名（模糊筛选）
     */
    private String name;
}
