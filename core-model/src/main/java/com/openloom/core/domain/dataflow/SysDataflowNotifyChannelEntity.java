package com.openloom.core.domain.dataflow;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.dataflow.proxy.SysDataflowNotifyChannelEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 数据流通知渠道实例：名称 + 类型编码 + 类型私有参数（JSON），供「消息通知」节点按 id 引用。
 * <p>类型协议由 {@code NotifyChannelSender} 实现提供（内置企业微信应用/机器人），业务新增实现即扩展渠道协议。</p>
 *
 * @since 0.0.1
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dataflow_notify_channel", comment = "数据流通知渠道实例")
@TableIndex(name = "idx_dfnc_type", fields = {"typeCode"}, comment = "按渠道类型筛选")
@EasyAlias("dataflowNotifyChannel")
@EntityFileProxy
@FieldNameConstants
public class SysDataflowNotifyChannelEntity extends CompEntity implements ProxyEntityAvailable<SysDataflowNotifyChannelEntity, SysDataflowNotifyChannelEntityProxy> {
    /**
     * 渠道名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "渠道名称", notNull = BoolDefault.TRUE)
    private String name;
    /**
     * 渠道类型编码（对应通知渠道发送器的 typeCode）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "渠道类型编码", notNull = BoolDefault.TRUE)
    private String typeCode;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enabled;
    /**
     * 渠道参数（JSON，字段由渠道类型的参数表单定义）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "渠道参数（JSON）")
    private String params;
    /**
     * 备注
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "备注")
    private String remark;
}
