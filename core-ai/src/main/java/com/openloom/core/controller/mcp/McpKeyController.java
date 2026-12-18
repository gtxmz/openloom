package com.openloom.core.controller.mcp;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.mcp.McpKeyQuery;
import com.openloom.core.domain.mcp.McpKeySaveDTO;
import com.openloom.core.service.mcp.IMcpKeyService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

/**
 * MCP 密钥管理接口：在 MCP 服务列表页维护密钥与授权工具
 */
@Controller
@Valid
@SuperAdmin
public class McpKeyController {
    @Inject
    private IMcpKeyService mcpKeyService;

    @Mapping("/mcpKey/list")
    public Object list(McpKeyQuery query) {
        return mcpKeyService.getPageList(query);
    }

    @Mapping("/mcpKey/getById")
    public Object getById(@NotNull(message = "密钥ID不能为空") Long id) {
        return mcpKeyService.getById(id);
    }

    @Mapping("/mcpKey/save")
    @Log(module = "MCP密钥", businessType = BusinessType.ADD_OR_UPDATE)
    public Object save(@NotNull(message = "请求参数不能为null") McpKeySaveDTO dto) {
        return mcpKeyService.save(dto);
    }

    @Mapping("/mcpKey/delete")
    @Log(module = "MCP密钥", businessType = BusinessType.DELETE)
    public void delete(@NotNull(message = "请求参数不能为null") List<Long> ids) {
        mcpKeyService.delete(ids);
    }

    @Mapping("/mcpKey/grantTree")
    public Object grantTree() {
        return mcpKeyService.grantTree();
    }
}