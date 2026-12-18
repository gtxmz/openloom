package com.openloom.core.service.impl.post;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.domain.Tree;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.PostNotFoundException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.TreeUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.domain.dept.SysDeptDTO;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.post.*;
import com.openloom.core.domain.post.proxy.SysPostEntityProxy;
import com.openloom.core.domain.res.SysResEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.SysUserPostEntity;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.dept.IDeptService;
import com.openloom.core.service.post.IPostService;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
@XSlf4j
@Valid
public class PostService extends BaseService<SysPostEntity, SysPostEntityProxy> implements IPostService, TableSyncProvider {
    @Inject
    protected IDeptService deptService;
    protected final String businessName = "岗位";

    /**
     * 获取岗位树（前端通用树形结构），用于展示或选择岗位
     */
    @Override
    @Cache(key = CacheKey.POST_SIMPLE_TREE + ":${compId}", seconds = 3600, tags = CacheKey.POST_TAG)
    public List<Tree> getSimpleTree(@NotNull("公司/租户ID不能为null") Long compId) {
        var postList = query()
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysPostEntity.class))))
                .where(post -> post.compId().eq(compId))
                .orderBy(post -> post.sort().asc()).toList();
        return TreeUtils.buildToTree(postList);
    }

    /**
     * 获取岗位列表
     *
     * @param query 请求参数，包含筛选条件、分页信息
     * @return 岗位列表
     */
    @Override
    public EasyPageResult<SysPostDTO> getPageList(@Validated @NotNull(message = "请求参数对象不能为空") PostListQuery query) {
        var list = query(post -> {
            if (query.getPostId() != null) {
                post.or(() -> {
                    post.id().eq(query.getPostId());
                    //祖籍串首尾带逗号，like(",id,")精确分段匹配
                    post.ancestors().like("," + query.getPostId() + ",");
                });
            }
            post.code().like(query.getCode());
            post.name().like(query.getName());
            post.type().eq(query.getType());
            post.enable().eq(query.getEnable());
        }).orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, post -> post.sort().asc())
                .select(SysPostDTO.class).toPageResult(query.getPageNum(), query.getPageSize());
        var postIdList = list.getData().stream().map(SysPostDTO::getId).toList();
        // 查询出的岗位对应的所有部门
        var deptList = db.queryable(SysPostDeptEntity.class)
                .where(postDept -> postDept.postId().in(postIdList))
                .toList();
        // 查询出的岗位对应的所有菜单
        var menuList = db.queryable(SysPostMenuEntity.class)
                .where(postMenu -> postMenu.postId().in(postIdList))
                .toList();
        // 查询出的岗位对应的所有角色
        var roleList = db.queryable(SysPostRoleEntity.class)
                .where(postRole -> postRole.postId().in(postIdList))
                .toList();
        // 查询出的岗位对应的所有资源
        var resList = db.queryable(SysPostResEntity.class)
                .where(postRes -> postRes.postId().in(postIdList))
                .toList();
        list.getData().forEach(post -> {
            // 设置当前岗位对应的部门
            post.setDept(deptList.stream().filter(i -> i.getPostId().equals(post.getId()))
                    .map(SysPostDeptEntity::getDeptId).findFirst().orElse(null));
            // 设置当前岗位对应的菜单
            post.setMenuList(menuList.stream().filter(i -> i.getPostId().equals(post.getId()))
                    .map(SysPostMenuEntity::getMenuId).toList());
            // 设置当前岗位对应的角色
            post.setRoleList(roleList.stream().filter(i -> i.getPostId().equals(post.getId()))
                    .map(SysPostRoleEntity::getRoleId).toList());
            // 设置当前岗位对应的资源
            var resListTmp = resList.stream().filter(i -> i.getPostId().equals(post.getId())).toList();
            post.setResList(resListTmp.stream().map(SysPostResEntity::getResId).toList());
            post.setResIncludeSubList(resListTmp.stream().filter(SysPostResEntity::getIncludeSub)
                    .map(SysPostResEntity::getResId).toList());
        });
        return list;
    }

    /**
     * 新增或更新
     *
     * @param dto 岗位信息（包含与部门、菜单、角色、资源的关联关系）
     */
    @Override
    @Lock(value = LockKey.POST_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.POST_TAG)
    public void addOrUpdate(@Validated @NotNull(message = "岗位信息参数不能为null") SysPostDTO dto) {
        // 新增时判断岗位编码是否已存在
        if (dto.getId() == null && query(post -> post.code().eq(dto.getCode())).any()) {
            throw new ArgumentException("岗位编码[" + dto.getCode() + "]已存在");
        }
        // 岗位编码被工作流等配置按业务键引用，创建后不允许修改
        if (dto.getId() != null) {
            var existing = queryById(dto.getId());
            if (existing != null && !java.util.Objects.equals(existing.getCode(), dto.getCode())) {
                throw new ArgumentException("岗位编码创建后不允许修改");
            }
        }
        if (dto.getParentId() != null && !query(post -> post.id().eq(dto.getParentId())).any()) {
            throw new ArgumentException("上级岗位ID[" + dto.getParentId() + "]不存在");
        }
        var entity = dto.toEntity();
        // 设置祖籍列表
        setAncestors(entity);
        if (dto.getId() == null) {// 新增
            entity.setId(IdUtils.getId());
            dto.setId(entity.getId());
            insert(entity);
        } else {// 更新
            update(entity);
        }
        updatePostMenu(dto);
        updatePostRes(dto);
        updatePostDept(dto);
        updatePostRole(dto);
    }

    /**
     * 删除岗位
     *
     * @param ids 岗位id列表
     */
    @Override
    @Transaction
    @Lock(value = LockKey.POST_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.POST_TAG)
    public void deletePost(List<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return;
        }
        // 查询该岗位及其所有子岗位的id列表
        var list = query(post -> post.or(() -> {
            //祖籍串首尾带逗号，like(",id,")精确分段匹配
            ids.forEach(id -> post.ancestors().like("," + id + ","));
            post.id().in(ids);
        })).selectColumn(post -> post.id()).toList();
        // 删除待删除岗位与其他数据的关联表
        // 岗位与部门
        db.deletable(SysPostDeptEntity.class)
                .where(postDept -> postDept.postId().in(list))
                .executeRows();
        // 岗位与菜单
        db.deletable(SysPostMenuEntity.class)
                .where(postMenu -> postMenu.postId().in(list))
                .executeRows();
        // 岗位与资源
        db.deletable(SysPostResEntity.class)
                .where(postRes -> postRes.postId().in(list))
                .executeRows();
        // 岗位与角色
        db.deletable(SysPostRoleEntity.class)
                .where(postRole -> postRole.postId().in(list))
                .executeRows();
        // 人员与岗位
        db.deletable(SysUserPostEntity.class)
                .where(userPost -> userPost.postId().in(list))
                .executeRows();
        // 删除岗位列表及其所有子岗位
        delete(post -> post.id().in(list));
    }

    @Override
    @CacheRemove(tags = CacheKey.POST_TAG)
    public void changeStatus(@NotNull(message = "id不能为空") Long id, @NotNull(message = "是否禁用不能为空") Boolean enable) {
        var entity = queryById(id);
        if (entity == null) {
            throw new PostNotFoundException(id);
        }
        updatable().setColumns(post -> post.enable().set(enable))
                .where(post -> post.or(() -> {
                    post.id().eq(id);
                    //所有子岗位（祖籍串首尾带逗号，like(",id,")精确分段匹配）
                    post.ancestors().like("," + id + ",");
                })).executeRows();
    }

    /**
     * 根据岗位查询绑定的部门列表
     *
     * @param postId 岗位ID
     * @return 部门列表
     */
    @Override
    public List<SysDeptDTO> getDeptList(Long postId) {
        if (postId == null) {
            throw new ArgumentException("岗位ID不能为空！");
        }
        var deptIdList = db.queryable(SysPostDeptEntity.class).
                where(postDept -> postDept.postId().eq(postId)).
                selectColumn(postDept -> postDept.deptId()).
                toList(Long.class);
        return deptService.getListByIds(deptIdList);
    }

    /**
     * 根据岗位查询关联的人员列表
     *
     * @param postId 岗位ID
     * @return 人员列表
     */
    @Override
    public List<SimpleSysUserDTO> getSimpleUserList(Long postId) {
        if (postId == null) {
            throw new ArgumentException("岗位ID不能为空！");
        }
        return db.queryable(SysUserEntity.class).
                leftJoin(SysUserPostEntity.class, (user, userPost) -> user.id().eq(userPost.userId())).//关联到用户岗位表
                        where((_, userPost) -> userPost.postId().eq(postId)).//筛选岗位ID
                        select(SimpleSysUserDTO.class).
                toList();
    }

    /**
     * 根据岗位查询绑定的资源列表
     *
     * @param postId 岗位ID
     * @return 资源列表
     */
    @Override
    public List<SysPostResDTO> getResList(Long postId) {
        if (postId == null) {
            throw new ArgumentException("岗位ID不能为空！");
        }
        return db.queryable(SysResEntity.class).
                leftJoin(SysPostResEntity.class, (res, postRes) -> postRes.resId().eq(res.id())).//关联到岗位资源表
                        where((_, postRes) -> postRes.postId().eq(postId)).//筛选岗位ID
                        select((res, postRes) -> Select.of(SysPostResDTO.class, res.FETCHER.allFields(), postRes.includeSub())).
                toList();
    }

    /**
     * 查下所有岗位列表
     */
    @Override
    public List<SysPostEntity> getList() {
        return query().orderBy(post -> post.sort().asc()).toList();
    }

    /**
     * 通过ID列表查询对应的岗位列表
     *
     * @param idList 岗位ID列表
     */
    @Override
    public List<SysPostEntity> getListByIds(List<Long> idList) {
        if (idList == null || idList.isEmpty()) {
            return new ArrayList<>();
        }
        return query(post -> post.id().in(idList)).orderBy(post -> post.sort().asc()).toList();
    }

    /**
     * 通过岗位编码列表查询对应的岗位列表
     *
     * @param codeList 岗位编码列表
     */
    @Override
    public List<SysPostEntity> getListByCodes(List<String> codeList) {
        if (codeList == null || codeList.isEmpty()) {
            return new ArrayList<>();
        }
        return query(post -> post.code().in(codeList)).orderBy(post -> post.sort().asc()).toList();
    }

    @Override
    public List<SysPostEntity> getListByMenu(Long menuId) {
        if (menuId == null) {
            return List.of();
        }
        return query(post -> post.menus().any(menu -> menu.id().eq(menuId))).toList();
    }

    /**
     * 通过岗位ID列表查询岗位与部门对照列表
     *
     * @param postIds 岗位ID列表
     * @return 岗位与部门对照列表
     */
    @Override
    public List<SysPostDeptEntity> getPostDeptList(List<Long> postIds) {
        AssertUtils.notNull(postIds, "岗位ID列表不能为空");
        return db.queryable(SysPostDeptEntity.class).where(postDept -> postDept.postId().in(postIds)).toList();
    }

    /**
     * 通过岗位ID列表查询部门ID列表
     *
     * @param postIds 岗位ID列表
     * @return 部门ID列表
     */
    @Override
    public List<Long> getDeptIdList(List<Long> postIds) {
        AssertUtils.notNull(postIds, "岗位ID列表不能为空");
        return db.queryable(SysPostDeptEntity.class).where(postDept -> postDept.postId().in(postIds)).
                selectColumn(postDept -> postDept.deptId()).toList();
    }

    /**
     * 修改岗位与菜单的关联关系
     *
     * @param dto 岗位信息（包含与菜单的绑定关系）
     */
    protected void updatePostMenu(SysPostDTO dto) {
        // 前端选择的菜单ID列表
        var menuIdList = dto.getMenuList() == null ? new ArrayList<Long>() : dto.getMenuList();
        // 从数据库中查询该菜单列表
        var dbMenuIdList = db.queryable(SysMenuEntity.class).whereByIds(menuIdList)
                .selectColumn(menu -> menu.id()).toList();
        // 查询出来的数量与选择的不一致
        if (dbMenuIdList.size() != menuIdList.size()) {
            var list = new ArrayList<String>();
            menuIdList.forEach(id -> {
                if (!dbMenuIdList.contains(id)) {
                    list.add(id.toString());
                }
            });
            // 差异不为空则报错
            if (!list.isEmpty()) {
                throw new ArgumentException("菜单ID[" + String.join(",", list) + "]不存在");
            }
        }
        // 当前岗位在系统中已有的菜单ID列表
        var dbPostMenuIdList = db.queryable(SysPostMenuEntity.class)
                .where(postMenu -> postMenu.postId().eq(dto.getId()))
                .selectColumn(postMenu -> postMenu.menuId()).toList();
        // 要新增的岗位与菜单关联列表
        var addPostMenuList = new ArrayList<SysPostMenuEntity>();
        // 要删除的岗位与菜单关联ID
        var delPostMenuIdList = new ArrayList<Long>();
        menuIdList.forEach(id -> {
            if (!dbPostMenuIdList.contains(id)) {
                var postMenuEntity = new SysPostMenuEntity();
                postMenuEntity.setId(IdUtils.getId());
                postMenuEntity.setPostId(dto.getId());
                postMenuEntity.setMenuId(id);
                addPostMenuList.add(postMenuEntity);
            }
        });
        dbPostMenuIdList.forEach(id -> {
            if (!menuIdList.contains(id)) {
                delPostMenuIdList.add(id);
            }
        });
        if (!addPostMenuList.isEmpty()) {
            db.insertable(addPostMenuList).batch().executeRows();
        }
        if (!delPostMenuIdList.isEmpty()) {
            db.deletable(SysPostMenuEntity.class)
                    .where(postMenu -> {
                        postMenu.menuId().in(delPostMenuIdList);
                        postMenu.postId().eq(dto.getId());
                    }).executeRows();
        }
    }

    /**
     * 修改岗位与资源的关联关系
     *
     * @param dto 岗位信息（包含与资源的绑定关系）
     */
    protected void updatePostRes(SysPostDTO dto) {
        // 前端选择的资源ID列表
        var resIdList = dto.getResList() == null ? new ArrayList<Long>() : dto.getResList();
        // 从数据库中查询该资源列表
        var dbResIdList = db.queryable(SysResEntity.class).whereByIds(resIdList)
                .selectColumn(res -> res.id()).toList();
        // 查询出来的数量与选择的不一致
        if (dbResIdList.size() != resIdList.size()) {
            var list = new ArrayList<String>();
            resIdList.forEach(id -> {
                if (!dbResIdList.contains(id)) {
                    list.add(id.toString());
                }
            });
            // 差异不为空则报错
            if (!list.isEmpty()) {
                throw new ArgumentException("资源ID[" + String.join(",", list) + "]不存在");
            }
        }
        // 当前岗位在系统中已有的资源列表
        var dbPostResList = db.queryable(SysPostResEntity.class)
                .where(postRes -> postRes.postId().eq(dto.getId())).toList();
        // 要新增的岗位与资源关联列表
        var addPostResList = new ArrayList<SysPostResEntity>();
        // 要更新的岗位与资源关联列表
        var updatePostResList = new ArrayList<SysPostResEntity>();
        // 要删除的岗位与资源关联ID
        var delPostResIdList = new ArrayList<Long>();
        var resIncludeSubList = dto.getResIncludeSubList() == null ? new ArrayList<Long>() : dto.getResIncludeSubList();
        // 遍历前端提交的资源ID列表
        resIdList.forEach(id -> {
            var postRes = dbPostResList.stream().filter(i -> i.getResId().equals(id)).findFirst().orElse(null);
            // 为空则说明系统中还没有该岗位与该资源的绑定关系
            if (postRes == null) {
                var postResEntity = new SysPostResEntity();
                postResEntity.setId(IdUtils.getId());
                postResEntity.setPostId(dto.getId());
                postResEntity.setResId(id);
                addPostResList.add(postResEntity);
            } else {
                // 不为空则说明已有绑定关系，此时判断【包含下级】字段是否一致，不一致则加入待更新列表
                var isIncludeSub = resIncludeSubList.contains(id);
                if (isIncludeSub != postRes.getIncludeSub()) {
                    postRes.setIncludeSub(isIncludeSub);
                    updatePostResList.add(postRes);
                }
            }
        });
        // 遍历当前岗位在系统中已有的资源列表
        dbPostResList.forEach(postRes -> {
            // 如果用户选择的资源列表不包含当前的，则加入待删除列表
            if (!resIdList.contains(postRes.getResId())) {
                delPostResIdList.add(postRes.getId());
            }
        });
        if (!addPostResList.isEmpty()) {
            db.insertable(addPostResList).batch().executeRows();
        }
        if (!updatePostResList.isEmpty()) {
            db.updatable(updatePostResList).batch().executeRows();
        }
        if (!delPostResIdList.isEmpty()) {
            db.deletable(SysPostResEntity.class).whereByIds(delPostResIdList).executeRows();
        }
    }

    /**
     * 修改岗位与部门的关联关系
     *
     * @param dto 岗位信息（包含与部门的绑定关系）
     */
    protected void updatePostDept(SysPostDTO dto) {
        if (!db.queryable(SysDeptEntity.class).whereById(dto.getDept()).any()) {
            throw new ArgumentException("部门ID[" + dto.getDept() + "]不存在");
        }
        var dbPostDeptEntityList = db.queryable(SysPostDeptEntity.class)
                .where(postDept -> postDept.postId().eq(dto.getId())).toList();
        var dbPostDeptEntity = dbPostDeptEntityList.stream().
                filter(i -> i.getDeptId().equals(dto.getDept())).findFirst().orElse(null);
        if (dbPostDeptEntity == null) {// 数据库中没有当前岗位与所选择的菜单的绑定关系，则新增
            var postDeptEntity = new SysPostDeptEntity();
            postDeptEntity.setId(IdUtils.getId());
            postDeptEntity.setPostId(dto.getId());
            postDeptEntity.setDeptId(dto.getDept());
            db.insertable(postDeptEntity).executeRows();
            // 如果dbPostDeptEntityList不为空，说明用户取消了选择，则删除
            if (!dbPostDeptEntityList.isEmpty()) {
                db.deletable(dbPostDeptEntityList).executeRows();
            }
        } else {
            // 如果数量大于1，说明岗位对应了多个部门，删除多余的
            if (dbPostDeptEntityList.size() > 1) {
                db.deletable(dbPostDeptEntityList.stream().filter(i -> !i.getId().equals(dbPostDeptEntity.getId()))
                        .toList()).executeRows();
            }
        }
    }

    /**
     * 修改岗位与角色的关联关系
     *
     * @param dto 岗位信息（包含与角色的绑定关系）
     */
    protected void updatePostRole(SysPostDTO dto) {
        // 前端选择的角色ID列表
        var roleIdList = dto.getRoleList() == null ? new ArrayList<Long>() : dto.getRoleList();
        // 从数据库中查询该角色列表
        var dbRoleIdList = db.queryable(SysRoleEntity.class).whereByIds(roleIdList)
                .selectColumn(role -> role.id()).toList();
        // 查询出来的数量与选择的不一致
        if (dbRoleIdList.size() != roleIdList.size()) {
            var list = new ArrayList<String>();
            roleIdList.forEach(id -> {
                if (!dbRoleIdList.contains(id)) {
                    list.add(id.toString());
                }
            });
            // 差异不为空则报错
            if (!list.isEmpty()) {
                throw new ArgumentException("角色ID[" + String.join(",", list) + "]不存在");
            }
        }
        // 当前岗位在系统中已有的角色ID列表
        var dbPostRoleIdList = db.queryable(SysPostRoleEntity.class)
                .where(postRole -> postRole.postId().eq(dto.getId()))
                .selectColumn(postRole -> postRole.roleId()).toList();
        // 要新增的岗位与角色关联列表
        var addPostRoleList = new ArrayList<SysPostRoleEntity>();
        // 要删除的岗位与角色关联ID中的角色ID
        var delPostRoleIdList = new ArrayList<Long>();
        roleIdList.forEach(id -> {
            if (!dbPostRoleIdList.contains(id)) {
                var postRoleEntity = new SysPostRoleEntity();
                postRoleEntity.setId(IdUtils.getId());
                postRoleEntity.setPostId(dto.getId());
                postRoleEntity.setRoleId(id);
                addPostRoleList.add(postRoleEntity);
            }
        });
        dbPostRoleIdList.forEach(id -> {
            if (!roleIdList.contains(id)) {
                delPostRoleIdList.add(id);
            }
        });
        if (!addPostRoleList.isEmpty()) {
            db.insertable(addPostRoleList).batch().executeRows();
        }
        if (!delPostRoleIdList.isEmpty()) {
            db.deletable(SysPostRoleEntity.class).where(postRole -> {
                postRole.postId().eq(dto.getId());
                postRole.roleId().in(delPostRoleIdList);
            }).executeRows();
        }
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysPostEntity.class, SysPostDeptEntity.class, SysPostMenuEntity.class, SysPostRoleEntity.class, SysPostResEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
