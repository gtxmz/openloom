package com.openloom.core.controller.log;

import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.log.*;
import com.openloom.core.domain.mcp.SysMcpCallLogQuery;
import com.openloom.core.service.log.ILogService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.web.sse.SseEmitter;

@Controller
@Mapping("/log")
@Post
@Valid
@XSlf4j
public class LogController {
    @Inject
    protected ILogService logService;

    @Mapping("/opLog/list")
    @AuthPerm(Perms.LOG_OP_LIST)
    @AccessLogIgnore
    public Object getOpLogList(@NotNull(message = "请求参数不能为空") SysOpLogQuery query) {
        return logService.queryOpLogByPage(query);
    }

    @Mapping("/opLog/detail")
    @AuthPerm(Perms.LOG_OP_LIST)
    @AccessLogIgnore
    public Object getOpLogDetail(@NotNull(message = "id不能为空") Long id) {
        return logService.getOpLogDetail(id);
    }

    @Mapping("/opLog/payload")
    @AuthPerm(Perms.LOG_OP_LIST)
    @AccessLogIgnore
    public String getOpLogPayload(@NotNull(message = "id不能为空") Long id,
                                  @NotNull(message = "field不能为空") String field) {
        return logService.readLogPayload("op", id, field);
    }

    @Mapping("/opLog/payload/storage")
    @AuthPerm(Perms.LOG_OP_LIST)
    @AccessLogIgnore
    public Object getOpLogPayloadStorage() {
        return logService.getPayloadStorage("op");
    }

    @Mapping("/opLog/payload/clean")
    @AuthPerm(Perms.LOG_OP_CLEAR)
    @Log(businessType = BusinessType.DELETE, module = "操作日志")
    @SuperAdmin
    public Object cleanOpLogPayload() {
        return logService.cleanPayload("op");
    }

    @Mapping("/reqLog/list")
    @AuthPerm(Perms.LOG_REQ_LIST)
    @AccessLogIgnore
    public Object getReqLogList(@NotNull(message = "请求参数不能为空") SysReqLogQuery query) {
        return logService.queryReqLogByPage(query);
    }

    @Mapping("/reqLog/detail")
    @AuthPerm(Perms.LOG_REQ_LIST)
    @AccessLogIgnore
    public Object getReqLogDetail(@NotNull(message = "id不能为空") Long id) {
        return logService.getReqLogDetail(id);
    }

    @Mapping("/reqLog/payload")
    @AuthPerm(Perms.LOG_REQ_LIST)
    @AccessLogIgnore
    public String getReqLogPayload(@NotNull(message = "id不能为空") Long id,
                                   @NotNull(message = "field不能为空") String field) {
        return logService.readLogPayload("req", id, field);
    }

    @Mapping("/reqLog/retryLog/payload")
    @AuthPerm(Perms.LOG_REQ_LIST)
    @AccessLogIgnore
    public String getReqRetryLogPayload(@NotNull(message = "id不能为空") Long id,
                                        @NotNull(message = "field不能为空") String field) {
        return logService.readRetryLogPayload(id, field);
    }

    @Mapping("/reqLog/payload/storage")
    @AuthPerm(Perms.LOG_REQ_LIST)
    @AccessLogIgnore
    public Object getReqLogPayloadStorage() {
        return logService.getPayloadStorage("req");
    }

    @Mapping("/reqLog/payload/clean")
    @AuthPerm(Perms.LOG_REQ_CLEAR)
    @Log(businessType = BusinessType.DELETE, module = "请求日志")
    @SuperAdmin
    public Object cleanReqLogPayload() {
        return logService.cleanPayload("req");
    }

    @Mapping("/reqLog/retryLog")
    @AuthPerm(Perms.LOG_REQ_LIST)
    public Object getReqRetryLogList(@NotNull(message = "logId不能为空") Long logId) {
        return logService.getReqRetryLogList(logId);
    }

    @Mapping("/reqLog/rePush")
    @AuthPerm(Perms.LOG_REQ_RE_PUSH)
    @Log(businessType = BusinessType.UPDATE, module = "请求日志")
    public void rePushReqLog(@NotNull(message = "logId不能为空") Long id) {
        logService.rePushReqLog(id);
    }

    @Mapping("/errLog/list")
    @AuthPerm(Perms.LOG_ERROR_LIST)
    public Object getErrorLogList(@NotNull(message = "请求参数不能为空") SysErrorLogQuery query) {
        return logService.queryErrorLogByPage(query);
    }

    @Mapping("/loginLog/list")
    @AuthPerm(Perms.LOG_LOGIN_LIST)
    public Object getLoginLogList(@NotNull(message = "请求参数不能为空") SysLoginLogQuery query) {
        return logService.queryLoginLogByPage(query);
    }

    @Mapping("/accessLog/list")
    @AuthPerm(Perms.LOG_ACCESS_LIST)
    @AccessLogIgnore
    public Object getAccessLogList(@NotNull(message = "请求参数不能为空") SysAccessLogQuery query) {
        return logService.queryAccessLogByPage(query);
    }

    @Mapping("/accessLog/detail")
    @AuthPerm(Perms.LOG_ACCESS_LIST)
    @AccessLogIgnore
    public Object getAccessLogDetail(@NotNull(message = "id不能为空") Long id) {
        return logService.getAccessLogDetail(id);
    }

    @Mapping("/accessLog/payload")
    @AuthPerm(Perms.LOG_ACCESS_LIST)
    @AccessLogIgnore
    public String getAccessLogPayload(@NotNull(message = "id不能为空") Long id,
                                      @NotNull(message = "field不能为空") String field) {
        return logService.readLogPayload("access", id, field);
    }

    @Mapping("/accessLog/payload/storage")
    @AuthPerm(Perms.LOG_ACCESS_LIST)
    @AccessLogIgnore
    public Object getAccessLogPayloadStorage() {
        return logService.getPayloadStorage("access");
    }

    @Mapping("/accessLog/payload/clean")
    @AuthPerm(Perms.LOG_ACCESS_CLEAR)
    @Log(businessType = BusinessType.DELETE, module = "访问日志")
    @SuperAdmin
    public Object cleanAccessLogPayload() {
        return logService.cleanPayload("access");
    }

    @Mapping("/accessLog/status")
    @AuthPerm(Perms.LOG_ACCESS_LIST)
    public ApiResult getAccessLogStatus() {
        return ApiResult.ok(logService.isRecordAccessLog());
    }

    @Mapping("/accessLog/changeStatus")
    @AuthPerm(Perms.LOG_ACCESS_CHANGE_STATUS)
    public void changeAccessLogStatus(@NotNull(message = "status不能为空") Boolean status) {
        logService.setRecordAccessLog(status);
    }

    @Mapping("/realTime")
    @SuperAdmin
    public SseEmitter realTimeLog() {
        return logService.getRealTimeLog();
    }

    @Mapping("/mcpLog/list")
    @SuperAdmin
    @AccessLogIgnore
    public Object getMcpCallLogList(@NotNull(message = "请求参数不能为空") SysMcpCallLogQuery query) {
        return logService.queryMcpCallLogByPage(query);
    }

    @Mapping("/mcpLog/payload")
    @SuperAdmin
    @AccessLogIgnore
    public String getMcpCallLogPayload(@NotNull(message = "id不能为空") Long id) {
        return logService.readMcpCallPayload(id);
    }

    @Mapping("/realTime/renewal")
    @SuperAdmin
    public void renewalRealTimeLog() {
        //前端开启实时日志后会定时调用本接口以确保日志会通过事件总线一直发布
        logService.renewal();
    }
}
