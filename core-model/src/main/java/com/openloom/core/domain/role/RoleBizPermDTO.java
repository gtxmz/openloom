package com.openloom.core.domain.role;

import lombok.Data;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

/**
 * 角色业务权限项（角色对某个业务的授权明细）
 */
@Data
public class RoleBizPermDTO {
    /**
     * 业务ID
     */
    @NotNull(message = "业务ID不能为空")
    private Long businessId;
    /**
     * 权限点列表，取值范围：page（列表）、get（详情）、start（发起）、flowEdit（编辑）、delete（删除）
     */
    @NotEmpty(message = "权限点列表不能为空")
    private List<String> perms;
}
