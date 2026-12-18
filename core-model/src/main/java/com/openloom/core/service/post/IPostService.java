package com.openloom.core.service.post;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.post.*;
import com.openloom.common.domain.Tree;
import com.openloom.core.domain.dept.SysDeptDTO;
import com.openloom.core.domain.user.SimpleSysUserDTO;

import java.util.List;

public interface IPostService {
    /**
     * 获取岗位树（前端通用树形结构），用于展示或选择岗位
     */
    List<Tree> getSimpleTree(Long compId);

    /**
     * 获取岗位列表
     *
     * @param query 请求参数，包含筛选条件、分页信息
     * @return 岗位列表
     */
    EasyPageResult<SysPostDTO> getPageList(PostListQuery query);

    /**
     * 新增或更新
     *
     * @param dto 岗位信息（包含与部门、菜单、角色、资源的关联关系）
     */
    void addOrUpdate(SysPostDTO dto);

    /**
     * 删除岗位
     *
     * @param ids 岗位id列表
     */

    void deletePost(List<Long> ids);

    /**
     * 禁用或启用岗位
     *
     * @param id     岗位ID
     * @param enable 是否启用
     */
    void changeStatus(Long id, Boolean enable);

    /**
     * 根据岗位查询绑定的部门列表
     *
     * @param postId 岗位ID
     * @return 部门列表
     */
    List<SysDeptDTO> getDeptList(Long postId);

    /**
     * 根据岗位查询关联的人员列表
     *
     * @param postId 岗位ID
     * @return 人员列表
     */
    List<SimpleSysUserDTO> getSimpleUserList(Long postId);

    /**
     * 根据岗位查询绑定的资源列表
     *
     * @param postId 岗位ID
     * @return 资源列表
     */
    List<SysPostResDTO> getResList(Long postId);

    /**
     * 查下所有岗位列表
     */
    List<SysPostEntity> getList();

    /**
     * 通过ID列表查询对应的岗位
     *
     * @param idList 岗位ID列表
     */
    List<SysPostEntity> getListByIds(List<Long> idList);

    /**
     * 通过岗位编码列表查询对应的岗位列表
     *
     * @param codeList 岗位编码列表
     */
    List<SysPostEntity> getListByCodes(List<String> codeList);

    /**
     * 通过菜单ID查询对应的岗位列表
     *
     * @param menuId 菜单ID
     * @return 岗位列表
     */
    List<SysPostEntity> getListByMenu(Long menuId);

    /**
     * 通过岗位ID列表查询岗位与部门对照列表
     *
     * @param postIds 岗位ID列表
     * @return 岗位与部门对照列表
     */
    List<SysPostDeptEntity> getPostDeptList(List<Long> postIds);

    /**
     * 通过岗位ID列表查询部门ID列表
     *
     * @param postIds 岗位ID列表
     * @return 部门ID列表
     */
    List<Long> getDeptIdList(List<Long> postIds);
}
