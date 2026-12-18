package com.openloom.core.controller.mcp;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.mcp.*;
import com.openloom.core.service.mcp.IMcpServerService;
import com.openloom.core.service.mcp.McpSessionService;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

/**
 * MCP 服务管理接口（服务 CRUD、启停、工具挂载、在线会话）
 */
@Controller
@Valid
@SuperAdmin
public class McpServerController {
    @Inject
    private IMcpServerService mcpServerService;
    @Inject
    private McpSessionService sessionService;

    @Mapping("/mcpServer/getById")
    public Object getById(@NotNull(message = "服务ID不能为空") Long id) {
        return mcpServerService.getById(id);
    }

    @Mapping("/mcpServer/list")
    public Object list(SysMcpServerQuery query) {
        return mcpServerService.getPageList(query);
    }

    @Mapping("/mcpServer/save")
    public Object save(@NotNull(message = "请求参数不能为null") SysMcpServerDTO dto) {
        return mcpServerService.save(dto);
    }

    @Mapping("/mcpServer/delete")
    @Log(module = "MCP服务", businessType = BusinessType.DELETE)
    public void delete(@NotNull(message = "请求参数不能为null") List<Long> ids) {
        mcpServerService.delete(ids);
    }

    @Mapping("/mcpServer/changeStatus")
    public void changeStatus(@NotNull(message = "请求参数不能为null") List<Long> ids,
                             @NotNull(message = "是否启用不能为空") Boolean enable) {
        mcpServerService.changeStatus(ids, enable);
    }

    @Mapping("/mcpServer/toolList")
    public Object toolList(@NotNull(message = "服务ID不能为空") Long serverId) {
        return mcpServerService.toolList(serverId);
    }

    @Mapping("/mcpServer/toolSave")
    public Object toolSave(@NotNull(message = "请求参数不能为null") SysMcpToolDTO dto) {
        return mcpServerService.toolSave(dto);
    }

    @Mapping("/mcpServer/toolDelete")
    @Log(module = "MCP服务", businessType = BusinessType.DELETE)
    public void toolDelete(@NotNull(message = "请求参数不能为null") List<Long> ids) {
        mcpServerService.toolDelete(ids);
    }

    @Mapping("/mcpServer/toolApi/getById")
    public Object toolApiGetById(@NotNull(message = "接口ID不能为空") Long apiId) {
        return mcpServerService.toolApiGetById(apiId);
    }

    @Mapping("/mcpServer/sessionList")
    public Object sessionList(@Nullable String serverKey) {
        return sessionService.listForAdmin(serverKey);
    }
}