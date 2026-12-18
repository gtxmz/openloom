package com.openloom.core.domain.log;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.log.proxy.SysWorkWechatSendLogEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 企业微信主动发送消息日志，只有写入与删除，故无需继承Entity
 */
@Data
@Table(value = "sys_workwx_send_log", comment = "企业微信主动发送消息日志（只有写入与删除）")
@TableIndex(name = "idx_workwx_send_log_time", fields = {"time"}, comment = "清理任务按时间删除")
@TableIndex(name = "idx_workwx_send_log_app_time", fields = {"appId", "time"}, comment = "按应用与时间检索发送记录")
@TableIndex(name = "idx_workwx_send_log_comp_time", fields = {"compId", "time"}, comment = "租户范围列表（含按时间过滤）")
@EasyAlias("workwxSendLog")
@EntityFileProxy
@FieldNameConstants
public class SysWorkWechatSendLogEntity implements ProxyEntityAvailable<SysWorkWechatSendLogEntity, SysWorkWechatSendLogEntityProxy> {
    /**
     * 表的主键，雪花id，数字较大，前端直接接收有可能会导致丢失精度，故在app.yml中longAsString配置为true，转json后会变成字符串
     */
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;
    /**
     * 企业微信应用ID，对应 sys_workwx_appinfo 的 id（应用可能被删除，日志保留ID便于追溯）
     */
    @Column(comment = "企业微信应用ID")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "企业微信应用ID")
    private Long appId;
    /**
     * 企业微信应用名称（快照，避免日志库与主库跨库联表）
     */
    @Column(comment = "企业微信应用名称")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100)
    private String appName;
    /**
     * 外部接口编码（如 workWeChatSendMsg、workWeChatRecallMsg）
     */
    @Column(comment = "外部接口编码")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50)
    private String apiConfigCode;
    /**
     * 消息类型（text/textcard/news/mpnews/image/recall/upload等）
     */
    @Column(comment = "消息类型")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 30)
    private String msgType;
    /**
     * 接收成员（多个以|分隔，@all表示全部）
     */
    @Column(comment = "接收成员")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000)
    private String touser;
    /**
     * 接收部门（多个以|分隔）
     */
    @Column(comment = "接收部门")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000)
    private String toparty;
    /**
     * 接收标签（多个以|分隔）
     */
    @Column(comment = "接收标签")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000)
    private String totag;
    /**
     * 请求体（超过长度截断）
     */
    @Column(comment = "请求体（超过长度截断）")
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT)
    private String body;
    /**
     * 接口返回结果（超过长度截断）
     */
    @Column(comment = "接口返回结果（超过长度截断）")
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT)
    private String result;
    /**
     * 消息id，用于撤回消息
     */
    @Column(comment = "消息id，用于撤回消息")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100)
    private String msgId;
    /**
     * 企业微信错误码（成功为0或空）
     */
    @Column(comment = "企业微信错误码")
    @TableColumn(kind = DynamicColumnKind.INT)
    private Integer errcode;
    /**
     * 企业微信错误信息（成功为空）
     */
    @Column(comment = "企业微信错误信息")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000)
    private String errmsg;
    /**
     * 是否成功
     */
    @Column(comment = "是否成功")
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    private Boolean success;
    /**
     * 请求耗时（毫秒）
     */
    @Column(comment = "请求耗时（毫秒）")
    @TableColumn(kind = DynamicColumnKind.INT)
    private Long cost;
    /**
     * 发送时间（请求结束时的时间）
     */
    @Column(comment = "发送时间")
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    private LocalDateTime time;
    /**
     * 公司租户ID
     */
    @Column(comment = "公司租户ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long compId;
}
