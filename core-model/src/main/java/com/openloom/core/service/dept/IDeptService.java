package com.openloom.core.service.dept;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.domain.Tree;
import com.openloom.core.domain.dept.DepListQuery;
import com.openloom.core.domain.dept.SysDeptResEntity;
import com.openloom.core.domain.dept.SysDeptDTO;

import java.util.List;

public interface IDeptService {
    /**
     * 获取简单的部门树形结构（前端需要的通用树形结构）
     *
     * @return 部门的树形结构
     */
    List<Tree> getSimpleTree(Long compId);

    /**
     * 获取部门树形结构
     *
     * @return 部门的树形结构
     */
    EasyPageResult<SysDeptDTO> getPageList(DepListQuery query);

    /**
     * 根据id列表查询部门数据
     *
     * @param idList 部门的Id列表
     * @return 部门数据列表（未构建成前端需要的树形）
     */
    List<SysDeptDTO> getListByIds(List<Long> idList);

    /**
     * 根据部门编码列表查询部门数据
     *
     * @param codeList 部门编码列表
     * @return 部门数据列表（未构建成前端需要的树形）
     */
    List<SysDeptDTO> getListByCodes(List<String> codeList);

    /**
     * 根据菜单ID查询部门列表
     *
     * @param menuId 菜单ID
     * @return 部门列表
     */
    List<SysDeptDTO> getListByMenu(Long menuId);

    /**
     * 根据部门ID列表查询部门与资源对照列表
     *
     * @param deptIds 部门ID列表
     * @return 部门与资源对照列表
     */
    List<SysDeptResEntity> getDeptResList(List<Long> deptIds);

    /**
     * 新增或更新部门
     *
     * @param dto 部门信息
     */
    void addOrUpdate(SysDeptDTO dto);

    /**
     * 删除部门
     *
     * @param ids 部门id列表
     */
    void delete(List<Long> ids);

    /**
     * 禁用或启用部门
     *
     * @param id     部门id
     * @param enable 是否启用
     */
    void changeStatus(Long id, Boolean enable);
}
