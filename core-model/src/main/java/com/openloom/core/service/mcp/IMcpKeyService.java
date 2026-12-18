package com.openloom.core.service.mcp;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.mcp.McpKeyDTO;
import com.openloom.core.domain.mcp.McpKeyGrantTreeDTO;
import com.openloom.core.domain.mcp.McpKeyQuery;
import com.openloom.core.domain.mcp.McpKeySaveDTO;
import com.openloom.core.domain.mcp.McpKeySaveResult;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * MCP 密钥：管理端维护（列表、详情、保存、删除、授权树）与端点鉴权（按凭据取密钥、按密钥取授权工具）
 */
public interface IMcpKeyService {
    /**
     * 分页列表：含密钥掩码、归属账号、授权范围与最近调用时间
     *
     * @param query 查询条件
     * @return 分页结果
     */
    EasyPageResult<McpKeyDTO> getPageList(McpKeyQuery query);

    /**
     * 详情：含授权工具ID清单（编辑回显）
     *
     * @param id 密钥ID
     * @return 密钥详情
     */
    McpKeyDTO getById(Long id);

    /**
     * 新建或编辑：新建返回明文密钥（仅此一次）；授权工具清单全量重写
     *
     * @param dto 保存入参
     * @return 保存结果
     */
    McpKeySaveResult save(McpKeySaveDTO dto);

    /**
     * 删除密钥（逻辑删除）并清理授权清单
     *
     * @param ids 密钥ID列表
     */
    void delete(List<Long> ids);

    /**
     * 授权树：服务为父节点、工具为子节点
     *
     * @return 授权树
     */
    List<McpKeyGrantTreeDTO> grantTree();

    /**
     * 按凭据摘要取密钥（端点鉴权热路径，带缓存）
     * <p>入参为明文凭据的 sha256 摘要，数据库中不保存明文凭据</p>
     *
     * @param accessKeyHash 凭据的 sha256 摘要（16进制）
     * @return 密钥，不存在返回null
     */
    @Nullable
    McpKeyDTO getByAccessKeyHash(@Nullable String accessKeyHash);

    /**
     * 密钥在指定服务下被授权的工具ID清单（带缓存）
     *
     * @param keyId    密钥ID
     * @param serverId 服务ID
     * @return 工具ID清单
     */
    @NonNull
    List<Long> authorizedToolIds(@Nullable Long keyId, @Nullable Long serverId);
}