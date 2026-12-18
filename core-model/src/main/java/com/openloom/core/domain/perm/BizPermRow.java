package com.openloom.core.domain.perm;

import lombok.Data;
import lombok.experimental.FieldNameConstants;

/**
 * 业务数据权限查询行（人员→业务与业务→人员双向视图共用）
 * 业务数据权限主体仅角色（sys_role_biz_perm），行粒度=用户×角色×业务，同一角色存在多来源时多行
 */
@Data
@FieldNameConstants
public class BizPermRow {
    /**
     * 用户ID
     */
    private Long userId;
    /**
     * 账号
     */
    private String account;
    /**
     * 姓名
     */
    private String name;
    /**
     * 业务ID
     */
    private Long businessId;
    /**
     * 业务名称
     */
    private String businessName;
    /**
     * 角色名称
     */
    private String roleName;
    /**
     * 权限点集合（逗号分隔，取值 page/get/start/flowEdit/delete）
     */
    private String perms;
    /**
     * 权限点中文标签（与 perms 同序，如「列表|发起」）
     */
    private String permLabels;
    /**
     * 权限来源链路（如 人员[a,b] ⇒ 岗位[x] ⇒ 角色[y] ⇒ 业务[z]）
     */
    private String sourceName;
}
