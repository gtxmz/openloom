package com.openloom.core.domain.msg.workwechat.appinfo;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.msg.workwechat.appinfo.proxy.SysWorkWechatAppInfoEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 企业微信应用信息
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_workwx_appinfo", comment = "企业微信应用信息")
@TableIndex(name = "workwx_appinfo_compid", fields = {"compId"}, comment = "（comp_id 外键）：按公司检索企微应用")
@EasyAlias("appinfo")
@EntityFileProxy
public class SysWorkWechatAppInfoEntity extends CompEntity implements ProxyEntityAvailable<SysWorkWechatAppInfoEntity, SysWorkWechatAppInfoEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "企业微信应用名称")
    private String name;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "企业ID")
    private String corpId;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "应用ID")
    private String agentId;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "应用密钥")
    private String corpSecret;
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序")
    private Integer sort;
    //推送消息用的token
    @TableColumn(kind = DynamicColumnKind.STRING, length = 700, comment = "推送消息用的token")
    private String token;
    //推送消息用的token的过期时间
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "推送消息用的token的过期时间")
    private LocalDateTime expireTime;
    //是否是默认的应用，只能有一个
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否是默认的应用，只能有一个")
    private Boolean fallback;

    public SysWorkWechatAppInfoDTO toDTO() {
        return BeanUtils.copyProperties(this, SysWorkWechatAppInfoDTO.class);
    }
}
