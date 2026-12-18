package com.openloom.core.service.mcp;

import com.openloom.core.domain.mcp.McpCaller;
import com.openloom.core.domain.mcp.McpToolCallResult;
import com.openloom.core.domain.mcp.McpToolViewDTO;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * MCP 工具：清单（对外与对内）与调用
 */
public interface IMcpToolService {
    /**
     * 服务内工具清单（对外 MCP 面）：工具启用、绑定接口已发布；
     * 携带密钥ID时只返回该密钥被授权的工具，未携带（平台内调用）时按调用者接口权限点过滤
     *
     * @param serverKey 服务键
     * @param keyId     MCP 密钥ID（可为空）
     * @return 工具清单（含 inputSchema）
     */
    List<McpToolViewDTO> listTools(String serverKey, @Nullable Long keyId);

    /**
     * 对平台AI可见的工具清单：aiEnabled=true 的服务，按当前登录用户权限点过滤
     *
     * @return 工具清单
     */
    List<McpToolViewDTO> listAiTools();

    /**
     * 调用工具：密钥授权校验（或权限点校验）、参数校验、只读策略、执行与调用日志。失败不抛异常，以结果携带错误码返回
     *
     * @param serverKey 服务键
     * @param toolName  对外工具名
     * @param arguments 工具参数
     * @param caller    调用方（日志与授权用；平台内AI调用可为null）
     * @return 调用结果
     */
    McpToolCallResult call(String serverKey, String toolName, Map<String, Object> arguments, @Nullable McpCaller caller);
}