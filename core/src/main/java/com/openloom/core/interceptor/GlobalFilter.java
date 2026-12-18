package com.openloom.core.interceptor;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.exceptions.ExceptionUtil;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.exception.IPNotAllowedException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.common.constant.HttpStatus;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.domain.log.SysErrorLogEntity;
import com.openloom.core.service.security.IAccessRestrictionService;
import com.openloom.core.service.log.ILogService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.FileUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Filter;
import org.noear.solon.core.handle.FilterChain;
import org.noear.solon.validation.ValidatorException;
import org.slf4j.MDC;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import com.openloom.core.service.impl.auth.AuthSupport;


/**
 * <a href="https://solon.noear.org/article/206">全局过滤器，做日志记录，异常处理</a>
 */
@XSlf4j
@Component
public class GlobalFilter implements Filter {
    @Inject
    protected ILogService logService;
    @Inject
    protected EasyEntityQuery db;
    @Inject
    protected IAccessRestrictionService arService;

    /**
     * 入口节点经 LeaderForwardFilter 转发的请求已生成 TraceId，优先复用保证跨节点日志串联；缺失或非法时新生成
     */
    private static Long resolveTraceId(Context ctx) {
        var header = ctx.header(LeaderForwardFilter.HEADER_TRACE_ID);
        if (StringUtils.isNotEmpty(header)) {
            try {
                return Long.parseLong(header.trim());
            } catch (NumberFormatException ignored) {
                // 非法值按缺失处理
            }
        }
        return IdUtils.getId();
    }

    /**
     * 执行过滤
     *
     * @param ctx   http上下文
     * @param chain 过滤器链
     */
    @Override
    public void doFilter(Context ctx, FilterChain chain) {
        ApiResult result = null;
        Throwable ex = null;
        var timer = DateUtil.timer();
        Long traceId = resolveTraceId(ctx);
        MDC.put("TRACE_ID", traceId.toString());
        try {
            // 性能埋点：仅动态接口路径，拆解访问控制与后续链路耗时（DEBUG 级别按需开启）
            boolean dfPerf = ctx.uri().getPath().startsWith("/dyApi/");
            long dfAccessStart = dfPerf ? System.currentTimeMillis() : 0L;
            // ip的正则不为空则校验访问者IP是否符合要求
            if (!arService.isAccessAllowed(ctx)) {
                throw new IPNotAllowedException();
            }
            long dfAccessDone = dfPerf ? System.currentTimeMillis() : 0L;
            // 将表单URL编码的参数放到context的paramMap中
            if (ctx.isFormUrlencoded()) {
                String body = ctx.body();
                if (StringUtils.isNotEmpty(body)) {
                    String[] pairs = body.split("&");
                    for (String pair : pairs) {
                        if (StringUtils.isNotEmpty(pair)) {
                            int idx = pair.indexOf("=");
                            if (idx > 0) {
                                String key;
                                String value;
                                try {
                                    key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                                    value = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                                } catch (IllegalArgumentException e) {
                                    // 畸形的URL编码（如非法%序列）返回400而不是500
                                    throw new BusinessException(HttpStatus.BAD_REQUEST, "请求参数的URL编码格式不正确");
                                }
                                ctx.paramMap().put(key, value);
                            }
                        }
                    }
                }
            }
            // 集群模式下 /master 写请求由 LeaderForwardFilter 在更外层透明转发到当前 leader，
            // 此处不再按固定主节点拒绝，避免故障转移窗口返回 503
            // 执行本次请求后续的处理代码
            long dfChainStart = dfPerf ? System.currentTimeMillis() : 0L;
            try {
                chain.doFilter(ctx);
            } finally {
                if (dfPerf) {
                    log.debug("[DF-PERF] http accessCheck={}ms chain={}ms",
                            dfAccessDone - dfAccessStart, System.currentTimeMillis() - dfChainStart);
                }
            }
            // 没有找到对应的处理函数，也就是接口不存在，返回404（Http状态码还是200，只是返回的json里的code是404)
            if (!ctx.getHandled()) {
                result = new ApiResult(HttpStatus.NOT_FOUND, "接口：" + ctx.path() + "不存在");
            }
        } catch (Throwable e) {// 处理当前接口的代码报错
            ex = e;
            if (e instanceof Exception) {
                // 如果是系统抛出的Exception则将异常包装成ApiResult返回给前端
                result = getApiResult(traceId, e);
            } else {
                // 非Exception则肯定是Error，直接描述为服务异常（如OutOfMemory等报错）
                result = ApiResult.error("服务异常，请联系管理员");
                log.error("系统发生错误", e);
            }
        } finally {
            // 无论成功还是异常都必须清理上传临时文件并复位“保留临时文件”标记：
            // 线程会被平台线程池复用，残留的临时文件与线程标记会串到后续请求或永久占满临时目录
            cleanupUploadTempFiles(ctx);
        }
        try {
            if (result != null) {
                try {
                    // 过滤器将结果返回前端
                    ctx.render(result);
                } catch (Throwable e) {
                    log.error("==> 渲染结果异常，请求地址：{}，具体信息：", ctx.url(), e);
                }
            }
            // 本次接口请求耗费的时间（毫秒）
            long cost = timer.interval();
            // 记录全局日志
            saveAccessLog(ex, cost, traceId);
            // 记录本次业务日志
            saveOpLog(ex, cost, traceId);
        } finally {
            // 线程变量在日志生成之后复位（日志实体依赖当前登录上下文），异常路径同样执行，避免线程复用时串租户
            MDC.clear();
            AuthSupport.clear();
        }
    }

    /**
     * 清理本请求上传的临时文件并复位“保留临时文件”的线程标记
     * <p>清理失败只记日志，不影响响应；标记复位必须无条件执行，避免线程复用后该线程后续请求的临时文件永不被删除</p>
     *
     * @param ctx http上下文
     */
    private void cleanupUploadTempFiles(Context ctx) {
        try {
            // 如果是文件上传，且临时文件没有被标记为无需删除，则删除临时文件
            if (ctx.isMultipartFormData() && !FileUtils.isDoNotDelTempFile()) {
                ctx.filesDelete();
            }
        } catch (Throwable e) {
            log.error("==> 清理上传临时文件失败，请求地址：{}，具体信息：", ctx.url(), e);
        } finally {
            try {
                FileUtils.resetDoNotDelTempFile();
            } catch (Throwable e) {
                log.error("==> 复位临时文件保留标记失败", e);
            }
        }
    }

    /**
     * 将本次接口请求上下文写入日志数据库
     *
     * @param ex   异常
     * @param cost 接口耗时（毫秒）
     */
    protected void saveAccessLog(Throwable ex, Long cost, Long traceId) {
        logService.addAccessLog(ex, cost, traceId);
    }

    /**
     * 将本次接口请求上下文写入业务数据库日志表
     *
     * @param ex   异常
     * @param cost 接口耗时（毫秒）
     */
    protected void saveOpLog(Throwable ex, Long cost, Long traceId) {
        logService.addOpLog(ex, cost, traceId);
    }

    /**
     * 将异常转为ApiResult，统一返回的内容格式
     *
     * @param traceId 追踪ID
     * @param e       异常
     */
    protected ApiResult getApiResult(Long traceId, Throwable e) {
        switch (e) {
            // 业务抛出的继承自BusinessException的异常以及ValidatorException异常在记录日志时不记录为error
            case BusinessException businessException -> {
                // 通用业务异常，直接返回给前端
                return new ApiResult(businessException.getCode(), businessException.getTitle(), businessException.getMsg(), null);
            }
            case ValidatorException validatorException -> {
                return new ApiResult(HttpStatus.ERROR, "参数校验异常", validatorException.getMessage(), null);
            }
            case null, default -> {
                // 未知异常打印详情
                log.error("==> 服务器未知异常，请求地址：{}，具体信息：", ContextUtils.getContext() != null ? ContextUtils.getContext().url() : "unknown", e);
                // 未知异常返回服务异常
                var errorLog = new SysErrorLogEntity();
                errorLog.setId(IdUtils.getId());
                if (e != null) {
                    errorLog.setStackTrace(ExceptionUtil.stacktraceToString(e, -1));
                }
                errorLog.setCreateTime(LocalDateTime.now());
                errorLog.setTraceId(traceId);
                errorLog.setUserId(AuthSupport.getLoginId());
                errorLog.setCompId(AuthSupport.getCompId());
                ThreadUtils.run(() -> {
                    try {
                        logService.addErrorLog(errorLog);
                    } catch (Throwable e1) {
                        log.error("==> 提交错误日志失败", e1);
                    }
                });
                return new ApiResult(HttpStatus.ERROR, "系统异常", "错误消息ID[" + errorLog.getId() + "]", null);
            }
        }
    }
}
