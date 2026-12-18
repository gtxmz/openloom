package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.ColumnIgnore;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.mcp.proxy.SysMcpCallLogEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * MCP 工具调用日志：每次 tools/call 异步落一行，用于审计与排障。
 * <p>参数在鉴权通过后才记录，且按凭证关键字脱敏并限长；超过阈值时 gzip 转存为独立正文文件，库内只留提示文案与文件ID。
 * 写入失败不影响调用结果</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_mcp_call_log", comment = "MCP工具调用日志")
@TableIndex(name = "idx_mcp_log_server_time", fields = {"serverKey", "createTime"}, comment = "按服务与时间检索调用记录")
@TableIndex(name = "idx_mcp_log_tool_time", fields = {"toolName", "createTime"}, comment = "按工具与时间检索调用记录")
@TableIndex(name = "idx_mcp_log_key_time", fields = {"keyId", "createTime"}, comment = "按密钥与时间检索调用记录（最近调用时间、按密钥审计）")
@EasyAlias("mcpCallLog")
@EntityFileProxy
@FieldNameConstants
public class SysMcpCallLogEntity extends Entity implements ProxyEntityAvailable<SysMcpCallLogEntity, SysMcpCallLogEntityProxy> {
    /**
     * 服务键（服务可能被删除，日志保留键值便于追溯）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "服务键")
    private String serverKey;
    /**
     * 工具名（对外名称，含服务前缀）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "工具名（对外名称）")
    private String toolName;
    /**
     * 绑定的动态接口ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "绑定的动态接口ID")
    private Long apiId;
    /**
     * 调用所用MCP密钥ID（平台内 AI 调用为空）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "调用所用MCP密钥ID")
    private Long keyId;
    /**
     * 密钥归属用户ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "密钥归属用户ID")
    private Long userId;
    /**
     * 调用链路标识（响应头与日志共用，便于对照请求日志）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "调用链路标识")
    private String traceId;
    /**
     * 执行耗时（毫秒）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "执行耗时（毫秒）")
    private Integer costMs;
    /**
     * 是否成功
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否成功")
    private Boolean ok;
    /**
     * 失败错误码（JSON-RPC 错误码；成功为空）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "失败错误码（JSON-RPC）")
    private Integer errorCode;
    /**
     * 返回行数（非列表结果为空）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "返回行数（非列表结果为空）")
    private Integer rowCount;
    /**
     * 参数摘要（SHA-256 前 16 位，不落原文）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "参数摘要（SHA-256前16位）")
    private String argsDigest;
    /**
     * 调用方IP
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "调用方IP")
    private String ip;
    /**
     * 会话标识（请求头 Mcp-Session-Id 或 SSE 的 sessionId）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "会话标识")
    private String sessionId;
    /**
     * 客户端名称（initialize 的 clientInfo.name）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "客户端名称")
    private String clientName;
    /**
     * 客户端版本（initialize 的 clientInfo.version）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "客户端版本")
    private String clientVersion;
    /**
     * 失败消息（成功为空）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "失败消息")
    private String errorMessage;
    /**
     * 参数文本（已脱敏并限长；未超阈值时为脱敏原文；超阈值时为提示文案）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "参数原文")
    private String args;
    /**
     * 参数字节数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "参数字节数")
    private Long argsSize;
    /**
     * 参数是否已转存为正文文件
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "参数是否已转存正文文件")
    private Boolean argsInPayload;
    /**
     * 参数正文文件ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "参数正文文件ID")
    private Long argsFileId;
    /**
     * 待转存的参数原文（写入前暂存，不入库）
     */
    @ColumnIgnore
    private String pendingArgs;
}