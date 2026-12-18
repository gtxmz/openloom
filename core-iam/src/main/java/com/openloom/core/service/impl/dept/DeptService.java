package com.openloom.core.service.impl.dept;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.domain.Tree;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.DeptNotFoundException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.TreeUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.domain.dept.*;
import com.openloom.core.domain.dept.proxy.SysDeptEntityProxy;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.post.SysPostDeptEntity;
import com.openloom.core.domain.res.SysResEntity;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.dept.IDeptService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.IdUtils;
import org.noear.solon.annotation.Component;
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
@Valid
public class DeptService extends BaseService<SysDeptEntity, SysDeptEntityProxy> implements IDeptService, TableSyncProvider {
    protected final String businessName = "部门";

    @Override
    @Cache(key = CacheKey.DEPT_SIMPLE_TREE + ":${compId}", seconds = 3600, tags = CacheKey.DEPT_TAG)
    public List<Tree> getSimpleTree(@NotNull(message = "公司/租户ID不能为null") Long compId) {
        //跨租户查询仅限超级管理员（与 UserService 跨租户查询口径一致），防止任意登录用户拉取其他租户组织架构
        if (!compId.equals(AuthSupport.getCompIdNotNull())) {
            AssertUtils.isTrue(AuthSupport.getUserInfoNotNull().isSuperAdmin(), "非超级管理员不能查询跨公司/租户的数据");
        }
        var deptList = query()
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysDeptEntity.class))))
                .where(dept -> dept.compId().eq(compId))
                .orderBy(dept -> dept.sort().asc()).toList();
        return TreeUtils.buildToTree(deptList);
    }

    @Override
    public EasyPageResult<SysDeptDTO> getPageList(@Validated @NotNull(message = "请求参数不能为null") DepListQuery query) {
        var list = query(dept -> {
            if (query.getDeptId() != null) {
                dept.or(() -> {
                    dept.id().eq(query.getDeptId());
                    //祖籍串首尾带逗号，like(",id,")精确分段匹配
                    dept.ancestors().like("," + query.getDeptId() + ",");
                });
            }
            dept.code().like(query.getCode());
            dept.name().like(query.getName());
            dept.type().eq(query.getType());
            dept.enable().eq(query.getEnable());
        }).orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, dept -> dept.sort().asc())
                .select(SysDeptDTO.class).toPageResult(query.getPageNum(), query.getPageSize());
        var deptIdList = list.getData().stream().map(SysDeptDTO::getId).toList();
        // 查询出的部门对应的所有菜单
        var menuList = db.queryable(SysDeptMenuEntity.class)
                .where(deptMenu -> deptMenu.deptId().in(deptIdList))
                .toList();
        // 查询出的部门对应的所有资源
        var resList = db.queryable(SysDeptResEntity.class)
                .where(deptRes -> deptRes.deptId().in(deptIdList))
                .toList();
        list.getData().forEach(dept -> {
            // 设置当前部门对应的菜单
            dept.setMenuList(menuList.stream().filter(i -> i.getDeptId().equals(dept.getId()))
                    .map(SysDeptMenuEntity::getMenuId).toList());
            // 设置允许下级部门继承的菜单
            dept.setMenuInheritList(menuList.stream()
                    .filter(i -> i.getDeptId().equals(dept.getId()) && i.getInherit().equals(true))
                    .map(SysDeptMenuEntity::getMenuId).toList());
            // 设置当前部门对应的资源
            var resListTmp = resList.stream().filter(i -> i.getDeptId().equals(dept.getId())).toList();
            dept.setResList(resListTmp.stream().map(SysDeptResEntity::getResId).toList());
            dept.setResIncludeSubList(resListTmp.stream().filter(SysDeptResEntity::getIncludeSub)
                    .map(SysDeptResEntity::getResId).toList());
            dept.setResInheritList(resListTmp.stream().filter(SysDeptResEntity::getInherit)
                    .map(SysDeptResEntity::getResId).toList());
        });
        return list;
    }

    @Override
    public List<SysDeptDTO> getListByIds(List<Long> idList) {
        if (idList == null || idList.isEmpty()) {
            return new ArrayList<>();
        }
        return queryByIds(idList, SysDeptDTO.class);
    }

    @Override
    public List<SysDeptDTO> getListByCodes(List<String> codeList) {
        if (ListUtils.isEmpty(codeList)) {
            return new ArrayList<>();
        }
        return query(dept -> dept.code().in(codeList)).select(SysDeptDTO.class).toList();
    }

    @Override
    public List<SysDeptDTO> getListByMenu(Long menuId) {
        if (menuId == null) {
            return List.of();
        }
        return query(dept -> dept.menus().any(menu -> menu.id().eq(menuId)))
                .select(SysDeptDTO.class).toList();
    }

    @Override
    public List<SysDeptResEntity> getDeptResList(List<Long> deptIds) {
        AssertUtils.notNull(deptIds, "deptIds不能为空");
        return db.queryable(SysDeptResEntity.class).where(deptRes -> deptRes.deptId().in(deptIds)).toList();
    }

    @Override
    @Lock(value = LockKey.DEPT_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.DEPT_TAG)
    public void addOrUpdate(@Validated @NotNull(message = "部门信息参数不能为null") SysDeptDTO dto) {
        // 新增时判断部门编码是否已存在
        if (dto.getId() == null && query(dept -> dept.code().eq(dto.getCode())).any()) {
            throw new ArgumentException("部门编码[" + dto.getCode() + "]已存在");
        }
        //部门编码被工作流等配置引用，创建后不允许修改
        if (dto.getId() != null) {
            var existing = queryById(dto.getId());
            if (existing != null && !java.util.Objects.equals(existing.getCode(), dto.getCode())) {
                throw new ArgumentException("部门编码创建后不允许修改");
            }
        }
        if (dto.getParentId() != null && !query(dept -> dept.id().eq(dto.getParentId())).any()) {
            throw new ArgumentException("上级部门ID[" + dto.getParentId() + "]不存在");
        }
        SysDeptEntity entity = dto.toEntity();
        // 设置祖籍列表
        setAncestors(entity);
        if (dto.getId() == null) {
            entity.setId(IdUtils.getId());
            dto.setId(entity.getId());
            insert(entity);
        } else {
            update(entity);
        }
        updateDeptMenu(dto);
        updateDeptRes(dto);
    }

    @Override
    @Lock(value = LockKey.DEPT_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.DEPT_TAG)
    public void delete(List<Long> ids) {
        if (ListUtils.isNotEmpty(ids)) {
            // 根据要删除的id列表查询出最终要删除的所有部门的id列表
            var deptIds = query(dept -> dept.or(() -> {
                dept.id().in(ids);
                ids.forEach(id -> {
                    if (id != null) {
                        //祖籍串首尾带逗号，like(",id,")精确分段匹配
                        dept.ancestors().like("," + id + ",");
                    }
                });
            })).selectColumn(dept -> dept.id()).toList();
            // 删除部门
            deleteByIds(deptIds);
            // 删除部门与菜单的关联关系
            db.deletable(SysDeptMenuEntity.class).where(deptMenu -> deptMenu.deptId().in(deptIds)).executeRows();
            // 删除部门与资源的关联关系
            db.deletable(SysDeptResEntity.class).where(deptRes -> deptRes.deptId().in(deptIds)).executeRows();
            // 删除部门与岗位关联关系
            db.deletable(SysPostDeptEntity.class).where(postDept -> postDept.deptId().in(deptIds)).executeRows();
        }
    }

    @Override
    @Lock(value = LockKey.DEPT_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.DEPT_TAG)
    public void changeStatus(@NotNull(message = "id不能为空") Long id, @NotNull(message = "是否禁用不能为空") Boolean enable) {
        var entity = queryById(id);
        if (entity == null) {
            throw new DeptNotFoundException(id);
        }
        updatable().setColumns(dept -> dept.enable().set(enable))
                .where(dept -> dept.or(() -> {
                    dept.id().eq(id);
                    //祖籍串首尾带逗号，like(",id,")精确分段匹配
                    dept.ancestors().like("," + id + ",");
                })).executeRows();
    }

    /**
     * 修改部门与菜单的关联关系
     *
     * @param dto 部门信息（包含与菜单的绑定关系）
     */
    protected void updateDeptMenu(SysDeptDTO dto) {
        // 前端选择的菜单ID列表
        List<Long> menuIdList = dto.getMenuList() == null ? new ArrayList<Long>() : dto.getMenuList();
        // 前端选择的允许继承的菜单ID列表
        List<Long> menuInheritList = dto.getMenuInheritList() == null ? new ArrayList<Long>() : dto.getMenuInheritList();
        // 从数据库中查询该菜单列表
        List<Long> dbMenuIdList = db.queryable(SysMenuEntity.class).whereByIds(menuIdList)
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
        // 当前部门在系统中已有的菜单关联列表
        var dbDeptMenuList = db.queryable(SysDeptMenuEntity.class)
                .where(deptMenu -> deptMenu.deptId().eq(dto.getId())).toList();
        // 要新增的部门与菜单关联列表
        var addDeptMenuList = new ArrayList<SysDeptMenuEntity>();
        // 要更新的部门与菜单关联列表
        var updateDeptMenuList = new ArrayList<SysDeptMenuEntity>();
        // 要删除的部门与菜单关联ID
        var delDeptMenuIdList = new ArrayList<Long>();
        menuIdList.forEach(id -> {
            var deptMenu = dbDeptMenuList.stream().filter(i -> i.getMenuId().equals(id)).findFirst().orElse(null);
            boolean inherit = menuInheritList.contains(id);
            if (deptMenu == null) {// 系统中不存在，则新增关联关系
                var deptMenuEntity = new SysDeptMenuEntity();
                deptMenuEntity.setId(IdUtils.getId());
                deptMenuEntity.setDeptId(dto.getId());
                deptMenuEntity.setMenuId(id);
                deptMenuEntity.setInherit(inherit);
                addDeptMenuList.add(deptMenuEntity);
            } else {
                // 系统中已存在关联关系但是【是否继承】字段不一致则加入更新列表
                if (deptMenu.getInherit() != inherit) {
                    deptMenu.setInherit(inherit);
                    updateDeptMenuList.add(deptMenu);
                }
            }
        });
        dbDeptMenuList.forEach(id -> {
            if (!menuIdList.contains(id.getMenuId())) {
                delDeptMenuIdList.add(id.getId());
            }
        });
        if (!addDeptMenuList.isEmpty()) {
            db.insertable(addDeptMenuList).batch().executeRows();
        }
        if (!updateDeptMenuList.isEmpty()) {
            db.updatable(updateDeptMenuList).batch().executeRows();
        }
        if (!delDeptMenuIdList.isEmpty()) {
            db.deletable(SysDeptMenuEntity.class).whereByIds(delDeptMenuIdList).executeRows();
        }
    }

    /**
     * 修改部门与资源的关联关系
     *
     * @param dto 部门信息（包含与资源的绑定关系）
     */
    protected void updateDeptRes(SysDeptDTO dto) {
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
        // 当前部门在系统中已有的资源列表
        var dbDeptResList = db.queryable(SysDeptResEntity.class)
                .where(deptRes -> deptRes.deptId().eq(dto.getId())).toList();
        // 要新增的部门与资源关联列表
        var addDeptResList = new ArrayList<SysDeptResEntity>();
        // 要更新的部门与资源关联列表
        var updateDeptResList = new ArrayList<SysDeptResEntity>();
        // 要删除的部门与资源关联ID
        var delDeptResIdList = new ArrayList<Long>();
        var resIncludeSubList = dto.getResIncludeSubList() == null ? new ArrayList<Long>() : dto.getResIncludeSubList();
        var resInheritList = dto.getResInheritList() == null ? new ArrayList<Long>() : dto.getResInheritList();
        // 遍历前端提交的资源ID列表
        resIdList.forEach(id -> {
            var deptRes = dbDeptResList.stream().filter(i -> i.getResId().equals(id)).findFirst().orElse(null);
            boolean includeSub = resIncludeSubList.contains(id);
            boolean inherit = resInheritList.contains(id);
            // 为空则说明系统中还没有该部门与该资源的绑定关系
            if (deptRes == null) {
                var deptResEntity = new SysDeptResEntity();
                deptResEntity.setId(IdUtils.getId());
                deptResEntity.setDeptId(dto.getId());
                deptResEntity.setResId(id);
                deptResEntity.setIncludeSub(includeSub);
                deptResEntity.setInherit(inherit);
                addDeptResList.add(deptResEntity);
            } else {
                // 不为空则说明已有绑定关系，此时判断【包含下级】及【是否继承】字段是否一致，不一致则加入待更新列表
                if (includeSub != deptRes.getIncludeSub() || inherit != deptRes.getInherit()) {
                    deptRes.setIncludeSub(includeSub);
                    deptRes.setInherit(inherit);
                    updateDeptResList.add(deptRes);
                }
            }
        });
        // 遍历当前部门在系统中已有的资源列表
        dbDeptResList.forEach(deptRes -> {
            // 如果用户选择的资源列表不包含当前的，则加入待删除列表
            if (!resIdList.contains(deptRes.getResId())) {
                delDeptResIdList.add(deptRes.getId());
            }
        });
        if (!addDeptResList.isEmpty()) {
            db.insertable(addDeptResList).batch().executeRows();
        }
        if (!updateDeptResList.isEmpty()) {
            db.updatable(updateDeptResList).batch().executeRows();
        }
        if (!delDeptResIdList.isEmpty()) {
            db.deletable(SysDeptResEntity.class).whereByIds(delDeptResIdList).executeRows();
        }
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysDeptEntity.class, SysDeptResEntity.class, SysDeptMenuEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
