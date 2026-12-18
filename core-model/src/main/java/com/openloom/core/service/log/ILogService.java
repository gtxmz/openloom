package com.openloom.core.service.log;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.log.*;
import com.openloom.core.domain.log.TaskLogQuery;
import com.openloom.core.domain.mcp.SysMcpCallLogDTO;
import com.openloom.core.domain.mcp.SysMcpCallLogEntity;
import com.openloom.core.domain.mcp.SysMcpCallLogQuery;
import com.openloom.core.domain.monitor.*;
import org.noear.solon.web.sse.SseEmitter;

import java.util.List;

public interface ILogService {
    /**
     * 添加操作日志
     *
     * @param opLogEntity 操作日志
     */
    void addOpLog(SysOpLogEntity opLogEntity);

    /**
     * 添加操作日志
     *
     * @param ex      异常
     * @param cost    耗时
     * @param traceId 链路ID
     */
    void addOpLog(Throwable ex, Long cost, Long traceId);

    /**
     * 添加访问日志
     *
     * @param accessLogEntity 访问日志
     */
    void addAccessLog(SysAccessLogEntity accessLogEntity);

    /**
     * 添加访问日志
     *
     * @param ex      异常
     * @param cost    耗时
     * @param traceId 链路ID
     */
    void addAccessLog(Throwable ex, Long cost, Long traceId);

    /**
     * 添加错误日志
     *
     * @param errorLog 错误日志
     */
    void addErrorLog(SysErrorLogEntity errorLog);

    /**
     * 添加登录日志
     *
     * @param loginLog 登录日志
     */
    void addLoginLog(SysLoginLogEntity loginLog);

    /**
     * 添加登录日志（异步）
     *
     * @param loginLog 登录日志
     */
    void addLoginLogAsync(SysLoginLogEntity loginLog);

    /**
     * 添加定时任务日志
     *
     * @param sysTaskLogEntity 定时任务日志
     */
    void addTaskLog(SysTaskLogEntity sysTaskLogEntity);

    /**
     * 更新定时任务日志
     *
     * @param id         日志ID
     * @param stackTrace 日志内容
     * @param success    是否成功
     * @param cost       执行时间
     */
    void updateTaskLog(Long id, String stackTrace, boolean success, long cost);

    /**
     * 分页查询访问日志
     *
     * @param query 请求参数
     * @return 访问日志分页列表
     */
    EasyPageResult<SysAccessLogDTO> queryAccessLogByPage(SysAccessLogQuery query);

    /**
     * 当前是否开启了访问日志记录
     *
     * @return 是否开启
     */
    boolean isRecordAccessLog();

    /**
     * 设置是否开启访问日志记录
     *
     * @param recordAccessLog 是否开启
     */
    void setRecordAccessLog(Boolean recordAccessLog);

    /**
     * 分页查询操作日志（要求公司/租户ID不能为空，因为只能查询该ID相关的数据）
     *
     * @param query 请求参数
     * @return 操作日志分页列表
     */
    EasyPageResult<SysOpLogDTO> queryOpLogByPage(SysOpLogQuery query);

    /**
     * 分页查询请求日志（要求公司/租户ID不能为空，因为只能查询该ID相关的数据）
     *
     * @param query 请求参数
     * @return 请求日志分页列表
     */
    EasyPageResult<SysReqLogDTO> queryReqLogByPage(SysReqLogQuery query);

    /**
     * 分页查询错误日志（只能查看当前登录的公司/租户的日志，超级管理员可查看compId字段为空的日志）
     *
     * @param query 请求参数
     * @return 错误日志分页列表
     */
    EasyPageResult<SysErrorLogDTO> queryErrorLogByPage(SysErrorLogQuery query);

    /**
     * 根据日志ID查询该日志对应的重试日志
     *
     * @param logId 日志的ID
     * @return 重试日志列表
     */
    List<SysReqLogRetryDTO> getReqRetryLogList(Long logId);

    /**
     * 查询访问日志详情（含正文，正文过大时仅为提示串，全文走正文接口）
     *
     * @param id 日志ID
     * @return 访问日志详情
     */
    SysAccessLogDTO getAccessLogDetail(Long id);

    /**
     * 查询操作日志详情（含正文，正文过大时仅为提示串，全文走正文接口）
     *
     * @param id 日志ID
     * @return 操作日志详情
     */
    SysOpLogDTO getOpLogDetail(Long id);

    /**
     * 查询请求日志详情（含正文，正文过大时仅为提示串，全文走正文接口）
     *
     * @param id 日志ID
     * @return 请求日志详情
     */
    SysReqLogDTO getReqLogDetail(Long id);

    /**
     * 读取一条日志中已转存为独立文件的正文全文
     *
     * @param type  日志类型：access（访问日志）、op（操作日志）、req（请求外部接口日志）
     * @param id    日志ID
     * @param field 正文字段：body（请求体）、result（响应体）
     * @return 正文全文
     */
    String readLogPayload(String type, Long id, String field);

    /**
     * 读取请求日志某次重试记录的正文全文
     *
     * @param id    重试记录ID
     * @param field 正文字段：body（请求体）、result（响应体）
     * @return 正文全文
     */
    String readRetryLogPayload(Long id, String field);

    /**
     * 添加 MCP 工具调用日志：参数原文按阈值入库或转存为独立正文文件，写库失败静默
     *
     * @param entry 调用日志（携带 pendingArgs 待转存参数原文）
     */
    void addMcpCallLog(SysMcpCallLogEntity entry);

    /**
     * 分页查询 MCP 工具调用日志
     *
     * @param query 查询参数
     * @return 调用日志分页列表
     */
    EasyPageResult<SysMcpCallLogDTO> queryMcpCallLogByPage(SysMcpCallLogQuery query);

    /**
     * 读取 MCP 工具调用日志的参数原文全文（已转存时为文件内容，否则为库内文本）
     *
     * @param id 调用日志ID
     * @return 参数原文
     */
    String readMcpCallPayload(Long id);

    /**
     * 查询某类日志的正文文件占用统计
     *
     * @param type 日志类型：access、op、req
     * @return 占用统计
     */
    LogPayloadStorageDTO getPayloadStorage(String type);

    /**
     * 清理某类日志中超过保留期的正文文件
     *
     * @param type 日志类型：access、op、req
     * @return 清理结果
     */
    LogPayloadCleanDTO cleanPayload(String type);

    /**
     * 分页查询登录日志（只能查询当前登录的公司/租户的日志）
     *
     * @param query 请求参数
     * @return 登录日志分页列表
     */
    EasyPageResult<SysLoginLogDTO> queryLoginLogByPage(SysLoginLogQuery query);

    /**
     * 分页获取定时任务日志列表
     *
     * @param query 查询参数
     * @return 定时任务日志列表
     */
    EasyPageResult<SysTaskLogDTO> getTaskLogPageList(TaskLogQuery query);

    /**
     * 重推请求日志
     *
     * @param id 日志ID
     */
    void rePushReqLog(Long id);

    /**
     * 清除过期日志
     */
    void clearExpLog();

    /**
     * 等待日志表结构同步完成（其他日志服务查询/清理前调用）
     */
    void awaitLogTables();

    /**
     * 清除登录日志（只能清除当前登录的公司/租户的日志）
     */
    void clearLoginLog();
    /**
     * 清空定时任务日志
     */
    void clearTaskLog();

    /**
     * 实时日志的SSE接口
     */
    SseEmitter getRealTimeLog();

    /**
     * 通过事件总线发布LogEvent，让LogBackAppender持续发布日志（其默认发布日志后会在10秒后停止，需定期调用以确保一直发送）
     */
    void renewal();

    /**
     * 采集系统监控数据（定时任务调用）：采样 -> 发布实时快照 -> 异步刷新磁盘 -> 落库
     */
    void collectMonitor();

    /**
     * 获取本节点实时快照（请求路径按需触发，5秒内复用缓存）
     *
     * @return 最新快照，监控未开启或首次采样尚未完成时为null
     */
    SysMonitorSnapshotDTO currentSnapshot();

    /**
     * 写入单行系统监控采样
     *
     * @param entity 采样实体
     */
    void addMonitorSample(SysMonitorSampleEntity entity);

    /**
     * 分页查询系统监控历史采样（只返回标量列，不含明细大文本）
     *
     * @param query 查询参数
     * @return 采样分页列表
     */
    EasyPageResult<SysMonitorSampleDTO> getMonitorHistory(MonitorQuery query);

    /**
     * 查询系统监控历史曲线（服务端按时间桶聚合，最多720点）
     *
     * @param query 查询参数
     * @return 曲线点列表
     */
    List<MonitorSeriesPointDTO> getMonitorSeries(MonitorSeriesQuery query);

    /**
     * 查询实时趋势缓冲（后端内存保留的最近30分钟采样点，按时间升序）
     *
     * @param query 查询参数
     * @return 采样点列表，监控未开启时为空
     */
    List<MonitorSeriesPointDTO> getMonitorTrend(MonitorTrendQuery query);

    /**
     * 当前是否开启了系统监控采集
     *
     * @return 是否开启
     */
    boolean isMonitorEnabled();
}
