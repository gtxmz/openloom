package com.openloom.core.service.impl.log;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.log.SysAccessLogEntity;
import com.openloom.core.domain.log.SysOpLogEntity;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.core.util.MultiMap;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;

/**
 * 日志实体装配：在服务层从请求上下文提取字段并填充实体，实体本身保持纯数据
 * <p>实体位于 domain 层，不得依赖 utils；日志入库所需的上下文读取统一收敛至此。</p>
 */
@XSlf4j
public final class LogEntityFactory {

    private LogEntityFactory() {
    }

    /**
     * 由请求上下文构建操作日志实体
     *
     * @param ctx  请求上下文
     * @param ex   未捕获异常（无异常时为空）
     * @param cost 接口耗时（毫秒）
     * @return 待入库的操作日志实体
     */
    public static SysOpLogEntity opLog(Context ctx, Throwable ex, Long cost) {
        SysOpLogEntity opLogEntity = new SysOpLogEntity();
        opLogEntity.setId(IdUtils.getId());
        //接口响应耗费的时间（毫秒）
        opLogEntity.setCost(cost);
        //访问者IP
        opLogEntity.setIp(IpUtils.getIp(ctx));
        //请求方法GET、POST、PUT、DELETE、OPTIONS
        opLogEntity.setMethod(ctx.method());
        //响应本次请求的action方法
        opLogEntity.setAction(ContextUtils.getActionName());
        //请求的URL（不含URL上的参数）
        opLogEntity.setUrl(ctx.url().length() > 2000 ? ctx.url().substring(0, 2000) : ctx.url());
        //url中的参数（例：a=1&b=xx）
        String queryStr = ctx.queryString() != null && ctx.queryString().length() > 4000 ?
                ctx.queryString().substring(0, 4000) : ctx.queryString();
        opLogEntity.setQueryString(queryStr);
        try {
            //请求体中的body内容，原文暂存于瞬态字段，由日志服务按阈值决定入库或转存独立文件
            if (!ctx.isMultipartFormData() || ctx.fileMap().isEmpty()) {
                opLogEntity.setPendingBody(ctx.body());
            } else {
                opLogEntity.setBody("body中含有文件，不记录完整body内容");
            }
        } catch (Throwable ignored) {
        }
        //请求头
        String headerStr = JsonUtils.serialize(ctx.headerMap().toValuesMap());
        if (headerStr != null && headerStr.getBytes().length > 65000) {
            headerStr = """
                    {"提示":["header过长"]}""";
        }
        opLogEntity.setRequestHeader(headerStr);
        //响应头
        var responseHeaderMap = new HashMap<String, Collection<String>>();
        for (var name : ctx.headerNamesOfResponse()) {
            responseHeaderMap.put(name, ctx.headerValuesOfResponse(name));
        }
        var responseHeaderStr = JsonUtils.serialize(responseHeaderMap);
        if (responseHeaderStr != null && responseHeaderStr.getBytes().length > 65000) {
            responseHeaderStr = """
                    {"提示":["header过长"]}""";
        }
        opLogEntity.setResponseHeader(responseHeaderStr);
        //访问时间
        opLogEntity.setTime(LocalDateTime.now());
        //本次请求的用户ID
        opLogEntity.setUserId(AuthSupport.getLoginId());
        //请求返回的Http状态码
        opLogEntity.setHttpStatus(ctx.status());
        if (ctx.attr("output") != null) {
            //请求返回的结果，原文暂存于瞬态字段，由日志服务按阈值决定入库或转存独立文件
            String result = ctx.attr("output").toString();
            opLogEntity.setPendingResult(result);
            try {
                //接口返回报文中的code
                opLogEntity.setResultCode(JsonUtils.selectObj(result, "$.code"));
            } catch (Throwable ignored) {
            }
        }
        if (ex != null) {//有异常则将异常堆栈信息写入日志
            //异常堆栈
            opLogEntity.setStackTrace(StringUtils.getStackTrace(ex));
        }
        String browserId = ctx.header("browserId");
        if (browserId != null && browserId.length() > 32) {
            browserId = browserId.substring(0, 32);
        }
        opLogEntity.setBrowserId(browserId);
        opLogEntity.setCompId(AuthSupport.getCompId());
        String browserStr = ContextUtils.getBrowser();
        if (browserStr == null) {
            browserStr = "";
        }
        opLogEntity.setBrowser(browserStr.length() > 50 ? browserStr.substring(0, 50) : browserStr);
        opLogEntity.setSuccess((
                (opLogEntity.getResultCode() == null && opLogEntity.getHttpStatus() == 200) ||
                        (opLogEntity.getResultCode() != null && opLogEntity.getResultCode() == 200))
                && opLogEntity.getStackTrace() == null);
        return opLogEntity;
    }

    /**
     * 由请求上下文构建全局接口日志实体
     *
     * @param ctx  请求上下文
     * @param ex   未捕获异常（无异常时为空）
     * @param cost 接口耗时（毫秒）
     * @return 待入库的接口日志实体
     */
    public static SysAccessLogEntity accessLog(Context ctx, Throwable ex, Long cost) {
        SysAccessLogEntity sysAccessLog = new SysAccessLogEntity();
        sysAccessLog.setId(IdUtils.getId());
        //接口响应耗费的时间（毫秒）
        sysAccessLog.setCost(cost);
        //访问者IP
        sysAccessLog.setIp(IpUtils.getIp(ctx));
        //请求方法GET、POST、PUT、DELETE、OPTIONS
        sysAccessLog.setMethod(ctx.method());
        //响应本次请求的action方法
        sysAccessLog.setAction(ContextUtils.getActionName());
        //请求的URL（不含URL上的参数）
        sysAccessLog.setUrl(ctx.url().length() > 2000 ? ctx.url().substring(0, 2000) : ctx.url());
        //url中的参数（例：a=1&b=xx）
        String queryStr = ctx.queryString() != null && ctx.queryString().length() > 2000 ?
                ctx.queryString().substring(0, 2000) : ctx.queryString();
        sysAccessLog.setQueryString(queryStr);
        MultiMap<UploadedFile> fileMap = null;
        try {
            if (ctx.isMultipartFormData()) {
                fileMap = ctx.fileMap();
            }
        } catch (Throwable e) {
            log.error("获取fileMap异常", e);
        }
        try {
            //请求体中的body内容，原文暂存于瞬态字段，由日志服务按阈值决定入库或转存独立文件
            if (fileMap == null || fileMap.isEmpty()) {
                sysAccessLog.setPendingBody(ctx.body());
            } else {
                sysAccessLog.setBody("body中含有文件，不记录完整body内容");
            }
        } catch (Throwable e) {
            log.error("获取body内容异常", e);
        }
        //请求中的Header内容
        String headerStr = JsonUtils.serialize(ctx.headerMap().toValuesMap());
        if (headerStr != null && headerStr.getBytes().length > 65000) {
            headerStr = """
                    {"提示":["header过长"]}""";
        }
        sysAccessLog.setRequestHeader(headerStr);
        var responseHeaderMap = new HashMap<String, Object>();
        for (var name : ctx.headerNamesOfResponse()) {
            responseHeaderMap.put(name, ctx.headerValuesOfResponse(name));
        }
        var responseHeaderStr = JsonUtils.serialize(responseHeaderMap);
        if (responseHeaderStr != null && responseHeaderStr.getBytes().length > 65000) {
            responseHeaderStr = """
                    {"提示":["header过长"]}""";
        }
        sysAccessLog.setResponseHeader(responseHeaderStr);
        //访问时间
        sysAccessLog.setTime(LocalDateTime.now());
        //本次请求的用户ID
        sysAccessLog.setUserId(AuthSupport.getLoginId());
        //请求返回的Http状态码
        sysAccessLog.setHttpStatus(ctx.status());
        if (ctx.attr("output") != null) {
            //请求返回的结果，原文暂存于瞬态字段，由日志服务按阈值决定入库或转存独立文件
            String result = ctx.attr("output").toString();
            sysAccessLog.setPendingResult(result);
            try {
                //接口返回报文中的code
                sysAccessLog.setResultCode(JsonUtils.selectObj(result, "$.code"));
            } catch (Throwable ignored) {
            }
        }
        if (ex != null) {//有异常则将异常堆栈信息写入日志
            //异常堆栈
            sysAccessLog.setStackTrace(StringUtils.getStackTrace(ex));
        }
        String browserId = ctx.header("browserId");
        if (browserId != null && browserId.length() > 32) {
            browserId = browserId.substring(0, 32);
        }
        sysAccessLog.setBrowserId(browserId);
        sysAccessLog.setCompId(AuthSupport.getCompId());
        String browserStr = ContextUtils.getBrowser();
        if (browserStr == null) {
            browserStr = "";
        }
        sysAccessLog.setBrowser(browserStr.length() > 50 ? browserStr.substring(0, 50) : browserStr);
        sysAccessLog.setSuccess((
                (sysAccessLog.getResultCode() == null && sysAccessLog.getHttpStatus() == 200) ||
                        (sysAccessLog.getResultCode() != null && sysAccessLog.getResultCode() == 200))
                && sysAccessLog.getStackTrace() == null);
        return sysAccessLog;
    }
}
