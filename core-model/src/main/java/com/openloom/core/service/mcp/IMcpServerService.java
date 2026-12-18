package com.openloom.core.service.mcp;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import com.openloom.core.domain.mcp.*;

import java.util.List;

/**
 * MCP 服务编排：服务 CRUD、工具挂载
 */
public interface IMcpServerService {
    /**
     * 按ID取服务（管理端）
     *
     * @param id 服务ID
     * @return 服务信息
     */
    SysMcpServerDTO getById(Long id);

    /**
     * 分页查询服务列表（含工具数、密钥数）
     *
     * @param query 查询条件
     * @return 服务分页结果
     */
    EasyPageResult<SysMcpServerDTO> getPageList(SysMcpServerQuery query);

    /**
     * 新增或修改服务（服务键应用层唯一校验）
     *
     * @param dto 服务信息
     * @return 服务ID
     */
    Long save(SysMcpServerDTO dto);

    /**
     * 删除服务（同时删除其工具挂载与密钥授权行，逻辑删除）
     *
     * @param ids 服务ID列表
     */
    void delete(List<Long> ids);

    /**
     * 启用/停用服务
     *
     * @param ids    服务ID列表
     * @param enable 是否启用
     */
    void changeStatus(List<Long> ids, Boolean enable);

    /**
     * 服务的工具清单（含绑定接口的名称/路径/类型/版本）
     *
     * @param serverId 服务ID
     * @return 工具清单
     */
    List<SysMcpToolDTO> toolList(Long serverId);

    /**
     * 新增或修改工具挂载（工具名服务内唯一）
     *
     * @param dto 工具信息
     * @return 工具ID
     */
    Long toolSave(SysMcpToolDTO dto);

    /**
     * 删除工具挂载（逻辑删除，同时清理密钥授权清单与无引用的MCP内建接口）
     *
     * @param ids 工具ID列表
     */
    void toolDelete(List<Long> ids);

    /**
     * 按ID取工具绑定的 MCP 内建接口（编辑回显）
     *
     * @param apiId 接口ID
     * @return 接口配置；不存在或非 MCP 来源返回null
     */
    SysDyApiDTO toolApiGetById(Long apiId);

    /**
     * 按服务键取启用的服务（MCP 端点热路径，带缓存）
     *
     * @param serverKey 服务键
     * @return 服务信息，不存在或停用返回null
     */
    SysMcpServerDTO getEnabledByKey(String serverKey);

    /**
     * 对内供给平台AI的服务清单（启用且 aiEnabled）
     *
     * @return 服务清单
     */
    List<SysMcpServerDTO> listAiEnabled();
}