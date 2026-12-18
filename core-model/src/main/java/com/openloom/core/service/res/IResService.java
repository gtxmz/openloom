package com.openloom.core.service.res;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.domain.Tree;
import com.openloom.core.domain.perm.PermOpType;
import com.openloom.core.domain.res.*;

import java.util.List;

public interface IResService {
    /**
     * 获取资源树（前端通用树形结构），用于展示或选择资源
     */
    List<Tree> getSimpleTree();

    /**
     * 查询根据用户权限过滤后的资源树
     *
     * @param userId 用户ID（为null则全部）
     * @return 资源树
     */
    List<SysResDTO> getTree(Long userId);

    /**
     * 获取资源列表
     *
     * @param query 请求参数，包含筛选条件、分页信息
     * @return 资源列表
     */
    EasyPageResult<SysResDTO> getPageList(ResListQuery query);

    /**
     * 根据指定用户返回其有权限访问的资源ID列表
     *
     * @return 有权访问的资源ID列表
     */
    List<Long> getIdListByUserId(Long userId);

    /**
     * 根据指定用户返回其有权限访问的资源列表（包含资源权限的来源）
     *
     * @param userId 用户ID
     * @return 有权限访问的资源列表（包含资源权限的来源）
     */
    List<SysResDTO> getDTOListByUserId(Long userId);

    /**
     * 查询被禁用的资源ID列表
     *
     * @param userId 用户ID
     * @return 被禁用的资源ID列表
     */
    List<Long> getDisabledByUser(Long userId);

    /**
     * 根据资源ID查询用户列表
     *
     * @param query 请求参数
     * @return 拥有该资源权限的用户列表分页结果
     */
    EasyPageResult<ResUser> getUsersByRes(ResUserQuery query);

    /**
     * 新增或修改资源
     *
     * @param dto 资源
     */
    void addOrUpdate(SysResDTO dto);


    /**
     * 删除资源
     *
     * @param ids 资源id列表
     */
    void delete(List<Long> ids);

    /**
     * 修改资源是否为全局资源
     *
     * @param id     资源id
     * @param global 是否为全局资源
     */
    void changeGlobal(Long id, Boolean global);

    /**
     * 禁用或取消禁用资源
     *
     * @param id     资源id
     * @param enable 是否启用
     */
    void changeStatus(Long id, Boolean enable);

    /**
     * 对用户与某个资源的权限进行操作（禁用、取消禁用、授权）
     *
     * @param userId     用户ID
     * @param resId      资源ID
     * @param type       操作类型
     * @param includeSub 是否包含子资源
     */
    void operate(Long userId, Long resId, PermOpType type, Boolean includeSub);
}
