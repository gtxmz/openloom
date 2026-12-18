package com.openloom.core.domain.log;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.log.proxy.SysOpLogEntityProxy;
import com.openloom.core.domain.user.SysUserEntity;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 操作日志（用户访问的关键接口日志）
 */
@Data
@Table(value = "sys_oplog", comment = "操作日志（用户访问的关键接口日志）")
@TableIndex(name = "idx_log_op_time", fields = {"time"}, comment = "清理任务按时间删除")
@TableIndex(name = "idx_log_op_comp_time", fields = {"compId", "time"}, comment = "租户范围列表（含按时间过滤）")
@EasyAlias("opLog")
@EntityFileProxy
@FieldNameConstants
public class SysOpLogEntity implements ProxyEntityAvailable<SysOpLogEntity, SysOpLogEntityProxy> {
    /**
     * 表的主键，雪花id，数字较大，前端直接接收有可能会导致丢失精度，故在app.yml中longAsString配置为true，转json后会变成字符串
     */
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;
    /**
     * 请求的地址
     */
    @Column(comment = "请求的地址")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000)
    private String url;
    /**
     * 请求方法（GET、POST、PUT、DELETE等）
     */
    @Column(comment = "请求方法（GET、POST、PUT、DELETE、OPTIONS）")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20)
    private String method;
    /**
     * 响应本次请求的action方法
     */
    @Column(comment = "响应本次请求的action方法")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500)
    private String action;
    /**
     * 请求者的IP
     */
    @Column(comment = "请求者IP")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50)
    private String ip;
    /**
     * url中的参数（例：a=1&b=xx）
     */
    @Column(comment = "url中的参数（例：a=1&b=xx）")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 4000)
    private String queryString;
    /**
     * 请求体中的body内容
     */
    @Column(comment = "请求体中的body内容")
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT)
    private String body;
    /**
     * 请求头
     */
    @Column(comment = "请求头")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 65000)
    private String requestHeader;
    /**
     * 响应头
     */
    @Column(comment = "响应头")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 65000)
    private String responseHeader;
    /**
     * 请求返回的结果
     */
    @Column(comment = "请求返回的结果")
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT)
    private String result;
    /**
     * 请求体字节数（UTF-8）
     */
    @Column(comment = "请求体字节数")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0)
    private Long bodySize;
    /**
     * 响应体字节数（UTF-8）
     */
    @Column(comment = "响应体字节数")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0)
    private Long resultSize;
    /**
     * 请求体是否已转存为独立正文文件
     */
    @Column(comment = "请求体是否已转存为独立正文文件")
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    private Boolean bodyInPayload;
    /**
     * 响应体是否已转存为独立正文文件
     */
    @Column(comment = "响应体是否已转存为独立正文文件")
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    private Boolean resultInPayload;
    /**
     * 请求体正文文件ID（文件服务中的文件ID）
     */
    @Column(comment = "请求体正文文件ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long bodyFileId;
    /**
     * 响应体正文文件ID（文件服务中的文件ID）
     */
    @Column(comment = "响应体正文文件ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long resultFileId;
    /**
     * 待转存的请求体原文，不映射数据库，仅用于把大正文带到异步写入任务
     */
    @ColumnIgnore
    private String pendingBody;
    /**
     * 待转存的响应体原文，不映射数据库，仅用于把大正文带到异步写入任务
     */
    @ColumnIgnore
    private String pendingResult;
    /**
     * 接口返回报文中的code
     */
    @Column(comment = "接口返回报文中的code")
    @TableColumn(kind = DynamicColumnKind.INT)
    private Integer resultCode;
    /**
     * 异常堆栈
     */
    @Column(comment = "异常堆栈")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20000)
    private String stackTrace;
    /**
     * 请求返回的Http状态码
     */
    @Column(comment = "请求返回的Http状态码")
    @TableColumn(kind = DynamicColumnKind.INT)
    private Integer httpStatus;
    /**
     * 访问时间
     */
    @Column(comment = "访问时间", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    private LocalDateTime time;
    /**
     * 本次请求的用户ID
     */
    @Column(comment = "本次请求的用户ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long userId;
    /**
     * 用户信息
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.userId)
    private SysUserEntity user;
    /**
     * 接口响应耗费的时间（毫秒）
     */
    @Column(comment = "接口响应耗费时间（毫秒）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0)
    private Long cost;
    /**
     * 链路追踪ID
     */
    @Column(comment = "跟踪ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long traceId;
    /**
     * 用户浏览器信息
     */
    @Column(comment = "用户浏览器信息")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50)
    private String browser;
    /**
     * 业务类型
     */
    @Column(comment = "业务类型")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20)
    private BusinessType businessType;
    /**
     * 所属模块
     */
    @Column(comment = "所属模块")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100)
    private String module;
    /**
     * 浏览器指纹ID
     */
    @Column(comment = "浏览器指纹ID")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32)
    private String browserId;
    /**
     * 公司/租户ID
     */
    @Column(comment = "公司/租户ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long compId;
    /**
     * 公司/租户
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.compId)
    private SysCompEntity company;
    /**
     * 请求是否成功
     */
    @Column(comment = "请求是否成功")
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    private Boolean success;
}
