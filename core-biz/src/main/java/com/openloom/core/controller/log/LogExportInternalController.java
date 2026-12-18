package com.openloom.core.controller.log;

import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.service.impl.log.export.LogExportRemoteClient;
import com.openloom.core.service.log.ILogFileExportNodeService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.core.handle.Context;

import java.io.IOException;

/**
 * 节点内部日志拉流接口：仅节点间调用，凭一次性令牌访问，不对外登录鉴权
 */
@Controller
@Mapping("/internal/logExport")
@XSlf4j
public class LogExportInternalController {
    @Inject
    private ILogFileExportNodeService nodeService;

    /**
     * 拉取本节点指定日期范围的明文事件流
     *
     * @param ctx http上下文（令牌取自请求头，日期范围取自查询参数）
     * @throws IOException 写响应失败
     */
    @Mapping("/stream")
    @Get
    @AuthIgnore
    @AccessLogIgnore
    public void stream(Context ctx) throws IOException {
        nodeService.stream(ctx.header(LogExportRemoteClient.TOKEN_HEADER),
                ctx.param("dateFrom"), ctx.param("dateTo"), ctx);
    }
}
