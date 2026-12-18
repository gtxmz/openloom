package com.openloom.core.domain.role;

import lombok.Data;

import java.util.List;

/**
 * 模块-业务节点（供角色业务权限配置选择，模块节点含业务列表）
 */
@Data
public class RoleBizPermNodeDTO {
    /**
     * 模块ID
     */
    private Long id;
    /**
     * 模块名称
     */
    private String name;
    /**
     * 该模块下启用的业务列表
     */
    private List<Business> businesses;

    /**
     * 业务项
     */
    @Data
    public static class Business {
        /**
         * 业务ID
         */
        private Long id;
        /**
         * 业务名称
         */
        private String name;
    }
}
