package com.openloom.core.domain.log;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.annotation.CompId;
import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.core.domain.api.SysApiConfigEntity;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.log.proxy.SysReqLogEntityProxy;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 系统请求外部的接口日志
 */
@Data
@Table(value = "sys_req_log", comment = "系统请求外部的接口日志")
@TableIndex(name = "idx_log_req_time", fields = {"time"}, comment = "清理任务按时间删除")
@TableIndex(name = "idx_log_req_comp_time", fields = {"compId", "time"}, comment = "租户范围列表（含按时间过滤）")
@TableIndex(name = "idx_log_req_config", fields = {"configId", "time"}, comment = "按接口配置查调用记录")
@EasyAlias("reqLog")
@EntityFileProxy
@FieldNameConstants
public class SysReqLogEntity implements ProxyEntityAvailable<SysReqLogEntity, SysReqLogEntityProxy> {
    /**
     * 表的主键，雪花id，数字较大，前端直接接收有可能会导致丢失精度，故在app.yml中longAsString配置为true，转json后会变成字符串
     */
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;
    /**
     * 对应的接口配置ID
     */
    @Column(comment = "接口配置ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long configId;
    /**
     * 对应的接口配置，若在where select orderBy等地方显示的用到了该字段则会自动隐式join，否则不会join
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.configId)
    private SysApiConfigEntity apiConfig;
    /**
     * 脚本执行结果
     */
    @Column(comment = "脚本执行结果")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20000)
    private String scriptResult;
    //以下的接口编码、名称、url、method等在接口配置中都有，为了防止接口配置改变导致历史的接口调用记录显示错误，把他们都存了下来
    /**
     * 接口编码
     */
    @Column(comment = "接口编码", nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50)
    private String code;
    /**
     * 接口名称
     */
    @Column(comment = "接口名称", nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100)
    private String name;
    /**
     * 请求的url
     */
    @Column(comment = "请求的url", nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000)
    private String url;
    /**
     * http请求类型
     */
    @Column(comment = "http请求类型", nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10)
    private HttpMethodEnum method;
    /**
     * 请求头
     */
    @Column(comment = "请求头")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20000)
    private Map<String, List<String>> requestHeader;
    /**
     * 请求体中的body内容
     */
    @Column(comment = "请求体中的body内容")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200000)
    private String body;
    /**
     * 请求返回的结果
     */
    @Column(comment = "请求返回的结果")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200000)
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
     * 响应头
     */
    @Column(comment = "响应头")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20000)
    private Map<String, List<String>> responseHeader;
    /**
     * 请求返回的Http状态码
     */
    @Column(comment = "请求返回的Http状态码")
    @TableColumn(kind = DynamicColumnKind.INT)
    private Integer httpStatus;
    /**
     * 本次调用是否成功
     */
    @Column(comment = "本次调用是否成功", nullable = false)
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    private boolean success;
    /**
     * 开始请求的时间
     */
    @Column(comment = "开始请求的时间", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    private LocalDateTime time;
    /**
     * 接口响应耗费的时间（毫秒）
     */
    @Column(comment = "接口响应耗费时间（毫秒）", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0)
    private Long cost;
    /**
     * 重试次数
     */
    @Column(comment = "重试次数", nullable = false)
    @TableColumn(kind = DynamicColumnKind.INT)
    private int retryCount = -1;
    /**
     * 是否已完成
     */
    @Column(comment = "是否已完成", nullable = false)
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    private boolean finish;
    /**
     * 是否可重试（如带文件的多媒体表单类的请求不支持重试）
     */
    @Column(comment = "是否可重试", nullable = false)
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    private Boolean retryable;
    /**
     * 公司/租户id
     */
    @CompId
    @Column(comment = "公司/租户ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long compId;
    /**
     * 发起请求的用户ID
     */
    @Column(comment = "发起请求的用户ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long userId;
    /**
     * 公司/租户
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.compId)
    private SysCompEntity company;

    public SysReqLogRetryEntity toRetryLog() {
        var retryLog = new SysReqLogRetryEntity();
        retryLog.setConfigId(configId);
        retryLog.setScriptResult(scriptResult);
        retryLog.setCode(code);
        retryLog.setName(name);
        retryLog.setUrl(url);
        retryLog.setMethod(method);
        retryLog.setRequestHeader(requestHeader);
        retryLog.setBody(body);
        retryLog.setResult(result);
        retryLog.setBodySize(bodySize);
        retryLog.setResultSize(resultSize);
        retryLog.setBodyInPayload(bodyInPayload);
        retryLog.setResultInPayload(resultInPayload);
        retryLog.setBodyFileId(bodyFileId);
        retryLog.setResultFileId(resultFileId);
        retryLog.setResponseHeader(responseHeader);
        retryLog.setHttpStatus(httpStatus);
        retryLog.setSuccess(success);
        retryLog.setTime(time);
        retryLog.setCost(cost);
        retryLog.setLogId(id);
        retryLog.setRetryCount(retryCount);
        retryLog.setCompId(compId);
        return retryLog;
    }
}
