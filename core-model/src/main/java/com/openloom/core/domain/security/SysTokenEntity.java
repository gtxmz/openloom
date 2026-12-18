package com.openloom.core.domain.security;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.security.proxy.SysTokenEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 自定义的token，一般用于接口对接
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_token", comment = "自定义的token，一般用于接口对接")
@TableIndex(name = "idx_token_token", fields = {"token"}, comment = "按token字符串定位token记录（鉴权主查询路径）")
@TableIndex(name = "token_user", fields = {"userId"}, comment = "按用户检索其token")
@TableIndex(name = "token_company", fields = {"compId"}, comment = "按公司检索token")
@EasyAlias("token")
@EntityFileProxy
public class SysTokenEntity extends CompEntity implements ProxyEntityAvailable<SysTokenEntity, SysTokenEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "token字符串")
    private String token;
    @TableColumn(kind = DynamicColumnKind.ID, comment = "用户id（对应sys_user表的id）")
    private Long userId;
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "允许访问的ip列表")
    private List<String> allowedIpList;
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "过期时间，为空表示长期有效")
    private LocalDateTime overdueTime;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "备注")
    private String remark;
}
