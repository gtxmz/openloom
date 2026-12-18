package com.openloom.core.service.impl.mcp;

import com.openloom.core.domain.mcp.SysMcpCallLogEntity;
import com.openloom.core.domain.mcp.proxy.SysMcpCallLogEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.mcp.IMcpCallLogService;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;

/**
 * MCP 调用日志实现：写失败静默，不影响工具调用主流程
 */
@Component
@XSlf4j
public class McpCallLogService extends BaseService<SysMcpCallLogEntity, SysMcpCallLogEntityProxy>
        implements IMcpCallLogService {

    @Override
    public void add(SysMcpCallLogEntity entry) {
        try {
            if (entry.getId() == null) {
                entry.setId(IdUtils.getId());
            }
            insert(entry);
        } catch (Throwable e) {
            log.warn("[MCP] 调用日志写入失败（不影响工具调用）", e);
        }
    }
}