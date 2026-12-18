package com.openloom.core.controller.mcp;

import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.mcp.McpCaller;
import com.openloom.core.domain.mcp.McpToolCallDTO;
import com.openloom.core.service.mcp.IMcpToolService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.IpUtils;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

/**
 * MCP 工具试调接口（管理态，仅超管）：与协议端点共用同一工具调用服务
 */
@Controller
@Valid
@SuperAdmin
public class McpApiController {
    @Inject
    private IMcpToolService mcpToolService;

    /**
     * 查看指定服务对当前调用者可见的工具清单
     *
     * @param serverKey 服务键
     * @return 工具清单（含 inputSchema）
     */
    @Mapping("/mcpApi/tools/list")
    public Object list(@NotBlank(message = "服务键不能为空") String serverKey) {
        return mcpToolService.listTools(serverKey, null);
    }

    /**
     * 试调工具（以当前登录用户身份执行，写调用日志）
     *
     * @param dto 调用参数
     * @param ctx 请求上下文（取IP）
     * @return 调用结果（成功文本或错误码）
     */
    @Mapping("/mcpApi/tools/call")
    public Object call(@NotNull(message = "请求参数不能为null") McpToolCallDTO dto, Context ctx) {
        return mcpToolService.call(dto.getServerKey(), dto.getToolName(), dto.getArguments(),
                new McpCaller(null, AuthSupport.getLoginId(), IpUtils.getIp(ctx), "admin-debug"));
    }
}