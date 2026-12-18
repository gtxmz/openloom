package com.openloom.core.domain.perm;

import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.util.List;

/**
 * 业务→人员查询行（按用户聚合去重，一人一行）
 * allSource 收集该用户在该业务下的全部权限来源链路（业务⇒角色⇒[岗位]⇒用户 方向，与菜单→用户口径一致），前端操作列弹窗展示
 */
@Data
@FieldNameConstants
public class BizPermUserRow {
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
     * 权限来源链路列表（每条如 业务[x] ⇒ 角色[y] ⇒ 岗位[z] ⇒ 用户[a,b]）
     */
    private List<String> allSource;
    /**
     * 命中权限点中文标签（多来源去重后用「、」连接，如「列表、发起」）
     */
    private String permLabels;
}
