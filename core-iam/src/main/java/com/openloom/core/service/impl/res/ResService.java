package com.openloom.core.service.impl.res;

import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.domain.Tree;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.ResNotFoundException;
import com.openloom.common.utils.*;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.dept.SysDeptResEntity;
import com.openloom.core.domain.perm.PermOpType;
import com.openloom.core.domain.post.SysPostDeptEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.post.SysPostResEntity;
import com.openloom.core.domain.post.SysPostRoleEntity;
import com.openloom.core.domain.res.*;
import com.openloom.core.domain.res.proxy.SysResEntityProxy;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.role.SysRoleResEntity;
import com.openloom.core.domain.user.*;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.res.IResService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.ValidUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.*;

@Component
@XSlf4j
@Valid
public class ResService extends BaseService<SysResEntity, SysResEntityProxy> implements IResService, TableSyncProvider {
    @Inject
    protected IUserService userService;
    protected final String businessName = "资源";

    /**
     * 获取资源树（前端通用树形结构），用于展示或选择资源
     */
    @Override
    public List<Tree> getSimpleTree() {
        var resList = query().orderBy(res -> res.sort().asc()).toList();
        return TreeUtils.buildToTree(resList);
    }

    @Override
    public List<SysResDTO> getTree(Long userId) {
        if (userId != null && userId.equals(0L)) {
            return List.of();
        }
        var allRes = query().orderBy(res -> res.sort().asc()).select(SysResDTO.class).toList();
        var resList = query(res -> {
            if (userId != null) {
                var idList = getIdListByUserId(userId);
                if (idList != null) {
                    res.id().in(idList);
                }
            }
        }).orderBy(res -> res.sort().asc()).select(SysResDTO.class).toList();
        // 需要在查询结果中增加的资源id列表，主要是查询出的资源可能不是一级资源，为了保持前端显示正确的树形结构，需要把它的所有上级资源都加上
        var addList = new ArrayList<Long>();
        // 遍历判断需要增加的资源Id
        resList.forEach(item -> addList.addAll(TreeUtils.getParentIds(allRes, item)));
        // 将数据库中查询到的筛选后的资源跟它的所有上级资源合并，用ArrayList包装是因为stream的toList返回的数组是无法进行remove操作的，会报错
        var result = new ArrayList<>(allRes.stream().filter(i ->
                resList.stream().anyMatch(item -> item.getId().equals(i.getId())) ||
                        addList.contains(i.getId())).toList());
        // 将一维的资源数组构建成前端的树形结构
        TreeUtils.build(result);
        return result;
    }

    @Override
    public EasyPageResult<SysResDTO> getPageList(@Validated @NotNull(message = "请求参数对象不能为空") ResListQuery query) {
        return query(res -> {
            if (query.getResId() != null) {
                res.or(() -> {
                    res.id().eq(query.getResId());
                    //祖籍串首尾带逗号，like(",id,")精确分段匹配
                    res.ancestors().like("," + query.getResId() + ",");
                });
            }
            res.global().eq(query.getGlobal());
            res.code().like(query.getCode());
            res.name().like(query.getName());
            res.enable().eq(query.getEnable());
        }).orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, post -> post.sort().asc())
                .select(SysResDTO.class).toPageResult(query.getPageNum(), query.getPageSize());
    }

    /**
     * 指定用户有权限访问的资源列表
     *
     * @return 有权访问的资源列表，null表示有所有资源的权限
     */
    @Override
    public List<Long> getIdListByUserId(Long userId) {
        AssertUtils.notNull(userId, "userId不能为空");
        // 超级管理员有所有资源的访问权限
        if (userService.isSuperAdmin(userId)) {
            return null;
        }
        var list = getDTOListByUserId(userId);
        return list.stream().map(resDTO -> resDTO.getId()).toList();
    }

    @Override
    public List<SysResDTO> getDTOListByUserId(Long userId) {
        AssertUtils.notNull(userId, "userId不能为空");
        var userEntity = userService.getById(userId);
        AssertUtils.notNull(userEntity, "用户ID[" + userId + "]不存在");
        var allResList = query().orderBy(res -> res.sort().asc()).toList();
        List<SysResDTO> adminList = null;
        // 管理员有所有资源的访问权限
        if (userEntity.getCompAdmin()) {
            adminList = allResList.stream().map(res -> {
                var dto = BeanUtils.copyProperties(res, SysResDTO.class);
                dto.setAllSource(new ArrayList<>(List.of("管理员")));
                return dto;
            }).toList();
        }
        // 查询被禁用的资源列表
        // 直接禁用的
        var blackResList = db.queryable(SysUserResEntity.class).where(userRes -> {
            userRes.userId().eq(userId);
            userRes.type().eq(UserResType.PROHIBIT);
        }).selectColumn(userRes -> userRes.resId()).toList();
        // 禁用时包含下级的ID列表
        var blackResListIncludeSub = db.queryable(SysUserResEntity.class).where(userRes -> {
            userRes.userId().eq(userId);
            userRes.type().eq(UserResType.PROHIBIT);
            userRes.includeSub().eq(true);
        }).selectColumn(userRes -> userRes.resId()).toList();
        // 上述ID列表对应的所有下级
        var subBlackResList = blackResListIncludeSub.isEmpty() ? null : query(res -> blackResListIncludeSub.forEach(resId -> {
            if (resId != null) {
                //祖籍串首尾带逗号，like(",id,")精确分段匹配
                res.ancestors().like("," + resId + ",");
            }
        })).selectColumn(res -> res.id()).toList();
        // 将下级的也添加到黑名单中
        if (subBlackResList != null) {
            blackResList.addAll(subBlackResList);
        }

        // 用户->岗位->资源
        var postResList = query()
                .leftJoin(SysPostResEntity.class, (res, postRes) -> res.id().eq(postRes.resId()))
                .leftJoin(SysPostEntity.class, (_, postRes, post) -> post.id().eq(postRes.postId()))
                .leftJoin(SysUserPostEntity.class, (_, _, post, userPost) -> userPost.postId().eq(post.id()))
                .where((_, _, _, userPost) -> userPost.userId().eq(userId))
                .select((res, postRes, post, _) -> Select.of(SysResDTO.class, res.FETCHER.allFields(), postRes.includeSub()
                        , res.expression().stringFormat("用户[{0},{1}] ⇒ 岗位[{2}] ⇒ 资源[{3}]", userEntity.getAccount(),
                                userEntity.getName(), post.name(), res.name()).as(SysResDTO.Fields.sourceName))).toList();
        // 下级资源列表
        var postResListSub = getSubList(allResList, postResList);
        setResFrom(postResList);
        setResFrom(postResListSub);

        // 用户->岗位->部门->资源
        // 直接与部门关联的
        var deptResList = query().leftJoin(SysDeptResEntity.class, (res, deptRes) -> res.id().eq(deptRes.resId()))
                .leftJoin(SysDeptEntity.class, (_, deptRes, dept) -> dept.id().eq(deptRes.deptId()))
                .leftJoin(SysPostDeptEntity.class, (_, _, dept, postDept) -> postDept.deptId().eq(dept.id()))
                .leftJoin(SysPostEntity.class, (_, _, _, postDept, post) -> post.id().eq(postDept.postId()))
                .leftJoin(SysUserPostEntity.class, (_, _, _, _, post, userPost) -> userPost.postId().eq(post.id()))
                .where((_, _, _, _, _, userPost) -> userPost.userId().eq(userId))
                .select((res, deptRes, dept, _, post, _) -> Select.of(SysResDTO.class, res.FETCHER.allFields(), deptRes.includeSub(),
                        res.expression().stringFormat("用户[{0},{1}]] ⇒ 岗位[{2}] ⇒ 部门[{3}] ⇒ 资源[{4}]", userEntity.getAccount(), userEntity.getName()
                                , post.name(), dept.name(), res.name()).as(SysResDTO.Fields.sourceName)))
                .toList();
        // 下级资源列表
        var deptResListSub = getSubList(allResList, deptResList);
        setResFrom(deptResList);
        setResFrom(deptResListSub);
        // 从上级部门继承的
        // 主岗位
        var mainPostEntity = db.queryable(SysPostEntity.class).leftJoin(SysUserPostEntity.class, (post, userPost) -> post.id().eq(userPost.postId()))
                .where((_, userPost) -> {
                    userPost.userId().eq(userId);
                    userPost.mainPost().eq(true);
                }).firstOrNull();
        List<SysResDTO> parentDeptResList = new ArrayList<>();
        List<SysResDTO> parentDeptResListSub = new ArrayList<>();
        if (mainPostEntity != null) {// 通过主岗位确认部门
            var deptEntity = db.queryable(SysDeptEntity.class).leftJoin(SysPostDeptEntity.class, (dept, postDept) -> dept.id().eq(postDept.deptId()))
                    .where((_, postDept) -> postDept.postId().eq(mainPostEntity.getId()))
                    .firstOrNull();
            if (deptEntity != null) {
                // 用户对应部门的所有上级部门
                var parentDeptIdList = new ArrayList<>(StringUtils.isEmpty(deptEntity.getAncestors()) ? List.of() :
                        Arrays.stream(deptEntity.getAncestors().split(",")).map(i -> {
                            try {
                                return Long.parseLong(i);
                            } catch (NumberFormatException e) {
                                return null;
                            }
                        }).filter(Objects::nonNull).toList());
                // 上级部门具备的资源权限并且允许下级部门继承的
                parentDeptResList = query()
                        .leftJoin(SysDeptResEntity.class, (res, deptRes) -> res.id().eq(deptRes.resId()))
                        .leftJoin(SysDeptEntity.class, (_, deptRes, dept) -> dept.id().eq(deptRes.deptId()))
                        .where((_, deptRes, dept) -> {
                            dept.id().in(parentDeptIdList);
                            deptRes.inherit().eq(true);
                        })
                        .select((res, deptRes, dept) -> Select.of(SysResDTO.class, res.FETCHER.allFields(), deptRes.includeSub(),
                                res.expression().stringFormat("用户[{0},{1}] ⇒ 主岗位[{2}] ⇒ 部门[{3}] ⇒ 继承自 ⇒ 部门[{4}] ⇒ 资源[{5}]",
                                                userEntity.getAccount(), userEntity.getName(), mainPostEntity.getName(), deptEntity.getName(),
                                                dept.name(), res.name()).
                                        as(SysResDTO.Fields.sourceName)))
                        .toList();
                // 下级资源列表
                parentDeptResListSub = getSubList(allResList, parentDeptResList);
                setResFrom(parentDeptResList);
                setResFrom(parentDeptResListSub);
            }
        }

        // 用户->角色->资源
        var roleResList = query()
                .leftJoin(SysRoleResEntity.class, (res, roleRes) -> roleRes.resId().eq(res.id()))
                .leftJoin(SysRoleEntity.class, (_, roleRes, role) -> roleRes.roleId().eq(role.id()))
                .leftJoin(SysUserRoleEntity.class, (_, _, role, userRole) -> userRole.roleId().eq(role.id()))
                .where((_, _, _, userRole) -> userRole.userId().eq(userId))
                .select((res, roleRes, role, _) -> Select.of(SysResDTO.class, res.FETCHER.allFields(), roleRes.includeSub(),
                        res.expression().stringFormat("用户[{0},{1}] ⇒ 角色[{2}] ⇒ 资源[{3}]",
                                        userEntity.getAccount(), userEntity.getName(), role.name(), res.name()).
                                as(SysResDTO.Fields.sourceName)))
                .toList();
        var roleResListSub = getSubList(allResList, roleResList);
        setResFrom(roleResList);
        setResFrom(roleResListSub);

        // 用户->岗位->角色->资源
        var postRoleResList = query()
                .leftJoin(SysRoleResEntity.class, (res, roleRes) -> roleRes.resId().eq(res.id()))
                .leftJoin(SysRoleEntity.class, (_, roleRes, role) -> roleRes.roleId().eq(role.id()))
                .leftJoin(SysPostRoleEntity.class, (_, _, role, postRole) -> postRole.roleId().eq(role.id()))
                .leftJoin(SysPostEntity.class, (_, _, _, postRole, post) -> post.id().eq(postRole.postId()))
                .leftJoin(SysUserPostEntity.class, (_, _, _, _, post, userPost) -> userPost.postId().eq(post.id()))
                .where((_, _, _, _, _, userPost) -> userPost.userId().eq(userId))
                .select((res, roleRes, role, _, post, _) -> Select.of(SysResDTO.class, res.FETCHER.allFields(), roleRes.includeSub(),
                        res.expression().stringFormat("用户[{0},{1}] ⇒ 岗位[{2}] ⇒ 角色[{3}] ⇒ 资源[{4}]", userEntity.getAccount(),
                                        userEntity.getName(), post.name(), role.name(), res.name()).
                                as(SysResDTO.Fields.sourceName)))
                .toList();
        var postRoleResListSub = getSubList(allResList, postRoleResList);
        setResFrom(postRoleResList);
        setResFrom(postRoleResListSub);

        // 用户->资源
        var userResList = query().leftJoin(SysUserResEntity.class, (res, userRes) -> res.id().eq(userRes.resId())).
                where((_, userRes) -> userRes.userId().eq(userId)).
                select((res, userRes) -> Select.of(SysResDTO.class, res.FETCHER.allFields(), userRes.includeSub(),
                        res.expression().stringFormat("用户[{0},{1}] ⇒ 资源[{2}]", userEntity.getAccount(), userEntity.getName(), res.name()).
                                as(SysResDTO.Fields.sourceName))).
                toList();
        var userResListSub = getSubList(allResList, userResList);
        setResFrom(userResList);
        setResFrom(userResListSub);

        // 全局资源
        var globalResList = query().
                where((res) -> res.global().eq(true)).
                select((res) -> Select.of(SysResDTO.class, res.FETCHER.allFields(),
                        res.expression().stringFormat("全局资源[{0}]", res.name()).
                                as(SysResDTO.Fields.sourceName))).
                toList();
        setResFrom(globalResList);
        var result = new ArrayList<SysResDTO>();
        addToResList(postResList, result, blackResList);
        addToResList(postResListSub, result, blackResList);
        addToResList(deptResList, result, blackResList);
        addToResList(deptResListSub, result, blackResList);
        addToResList(parentDeptResList, result, blackResList);
        addToResList(parentDeptResListSub, result, blackResList);
        addToResList(roleResList, result, blackResList);
        addToResList(roleResListSub, result, blackResList);
        addToResList(postRoleResList, result, blackResList);
        addToResList(postRoleResListSub, result, blackResList);
        addToResList(userResList, result, blackResList);
        addToResList(userResListSub, result, blackResList);
        addToResList(adminList, result, blackResList);
        addToResList(globalResList, result, blackResList);
        result.sort(Comparator.comparing(SysResDTO::getSort));
        return result;
    }

    @Override
    public List<Long> getDisabledByUser(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return db.queryable(SysUserResEntity.class)
                .where(userRes -> {
                    userRes.userId().eq(userId);
                    userRes.type().eq(UserResType.PROHIBIT);
                }).selectColumn(userRes -> userRes.resId()).toList();
    }

    @Override
    public EasyPageResult<ResUser> getUsersByRes(@NotNull(message = "请求参数不能为空") ResUserQuery query) {
        var resId = query.getResId();
        if (resId == null || resId.equals(0L)) {
            return new DefaultPageResult<>(0, List.of());
        }
        var resEntity = queryById(resId);
        AssertUtils.notNull(resEntity, "资源ID[" + resId + "]不存在");
        List<ResUser> result = new ArrayList<>();
        // 当前查询的资源的所有父资源ID列表
        List<Long> parentResIds = resEntity.getAncestors() == null ? List.of() :
                Arrays.stream(resEntity.getAncestors().split(",")).filter(StringUtils::isNotEmpty).map(Long::parseLong).toList();
        // 被禁用了该资源权限的用户
        var disabledUsers = query()
                .leftJoin(SysUserResEntity.class, (res, userRes) -> res.id().eq(userRes.resId()))
                .leftJoin(SysUserEntity.class, (_, userRes, user) -> userRes.userId().eq(user.id()))
                .where((res, userRes, user) -> {
                    res.or(() -> {
                        // 资源直接被禁用的
                        res.and(() -> {
                            res.id().eq(resId);
                            userRes.type().eq(UserResType.PROHIBIT);
                        });
                        // 资源的上级被禁用并且包含下级字段为真
                        res.and(() -> {
                            res.id().in(parentResIds);
                            userRes.includeSub().eq(true);
                            userRes.type().eq(UserResType.PROHIBIT);
                        });
                    });
                    user.account().like(query.getAccount());
                    user.name().like(query.getName());
                }).select((res, userRes, user) -> Select.of(ResUser.class, user.id(), user.account(), user.name(), userRes.resId(),
                        res.expression().constant("禁用").as(ResUser.Fields.sourceName),
                        res.expression().constant(false).as(ResUser.Fields.enable))).toList();
        // 资源->用户
        var resUserList = query()
                .leftJoin(SysUserResEntity.class, (res, userRes) -> res.id().eq(userRes.resId()))
                .leftJoin(SysUserEntity.class, (_, userRes, user) -> userRes.userId().eq(user.id()))
                .where((_, userRes, user) -> {
                    userRes.or(() -> {
                        // 直接关联的
                        userRes.resId().eq(resId);
                        // 从上级资源继承的
                        userRes.and(() -> {
                            userRes.resId().in(parentResIds);
                            userRes.includeSub().eq(true);
                        });
                    });
                    userRes.type().eq(UserResType.AUTHORIZE);
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                })
                .select((res, userRes, user) -> Select.of(ResUser.class, user.id(), user.account(), user.name(), userRes.resId(),
                        user.expression().stringFormat("资源[{0}] ⇒ 用户[{1},{2}]", res.name(), user.account(), user.name()).
                                as(ResUser.Fields.sourceName),
                        user.expression().constant(true).as(ResUser.Fields.enable)))
                .toList();
        resUserList.forEach(resUser -> {
            if (parentResIds.contains(resUser.getResId())) {
                resUser.setSourceName("资源[" + resEntity.getName() + "] ⇒ 上级" + resUser.getSourceName());
            }
        });
        addToUserList(resUserList, result, disabledUsers);
        // 资源->岗位->用户
        var resPostUserList = query()
                .leftJoin(SysPostResEntity.class, (res, postRes) -> res.id().eq(postRes.resId()))
                .leftJoin(SysPostEntity.class, (_, postRes, post) -> postRes.postId().eq(post.id()))
                .leftJoin(SysUserPostEntity.class, (_, _, post, userPost) -> post.id().eq(userPost.postId()))
                .leftJoin(SysUserEntity.class, (_, _, _, userPost, user) -> userPost.userId().eq(user.id()))
                .where((_, postRes, _, _, user) -> {
                    postRes.or(() -> {
                        postRes.resId().eq(resId);
                        postRes.and(() -> {
                            postRes.resId().in(parentResIds);
                            postRes.includeSub().eq(true);
                        });
                    });
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                })
                .select((res, postRes, post, _, user) -> Select.of(ResUser.class, user.id(), user.account(), user.name(), postRes.resId(),
                        user.expression().stringFormat("资源[{0}] ⇒ 岗位[{1}] ⇒ 用户[{2},{3}]", res.name(), post.name(), user.account(), user.name()).
                                as(ResUser.Fields.sourceName),
                        user.expression().constant(true).as(ResUser.Fields.enable)))
                .toList();
        resPostUserList.forEach(resUser -> {
            if (parentResIds.contains(resUser.getResId())) {
                resUser.setSourceName("资源[" + resEntity.getName() + "] ⇒ 上级" + resUser.getSourceName());
            }
        });
        addToUserList(resPostUserList, result, disabledUsers);
        // 资源->部门->岗位->用户（直接关联部门的）
        var resDeptUserList = query()
                .leftJoin(SysDeptResEntity.class, (res, deptRes) -> res.id().eq(deptRes.resId()))
                .leftJoin(SysDeptEntity.class, (_, deptRes, dept) -> deptRes.deptId().eq(dept.id()))
                .leftJoin(SysPostDeptEntity.class, (_, _, dept, postDept) -> postDept.deptId().eq(dept.id()))
                .leftJoin(SysPostEntity.class, (_, _, _, postDept, post) -> postDept.postId().eq(post.id()))
                .leftJoin(SysUserPostEntity.class, (_, _, _, _, post, userPost) -> userPost.postId().eq(post.id()))
                .leftJoin(SysUserEntity.class, (_, _, _, _, _, userPost, user) -> userPost.userId().eq(user.id()))
                .where((_, deptRes, _, _, _, userPost, user) -> {
                    deptRes.or(() -> {
                        deptRes.resId().eq(resId);
                        deptRes.and(() -> {
                            deptRes.resId().in(parentResIds);
                            deptRes.includeSub().eq(true);
                        });
                    });
                    userPost.mainPost().eq(true);// 主岗位
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                })
                .select((res, deptRes, _, _, post, _, user) -> Select.of(ResUser.class, user.id(), user.account(),
                        user.name(), deptRes.resId(), user.expression().stringFormat("资源[{0}] ⇒ 岗位[{1}] ⇒ 用户[{2},{3}]",
                                res.name(), post.name(), user.account(), user.name()).as(ResUser.Fields.sourceName),
                        user.expression().constant(true).as(ResUser.Fields.enable)))
                .toList();
        resDeptUserList.forEach(resUser -> {
            if (parentResIds.contains(resUser.getResId())) {
                resUser.setSourceName("资源[" + resEntity.getName() + "] ⇒ 上级" + resUser.getSourceName());
            }
        });
        addToUserList(resDeptUserList, result, disabledUsers);
        // 资源->部门->岗位->用户（从上级部门继承的）
        var resParentDeptUserList = query()
                .leftJoin(SysDeptResEntity.class, (res, deptRes) -> res.id().eq(deptRes.resId()))
                .leftJoin(SysDeptEntity.class, (_, deptRes, parentDept) -> deptRes.deptId().eq(parentDept.id()))
                .leftJoin(SysDeptEntity.class, (_, deptRes, _, dept) -> {
                    deptRes.inherit().eq(true);// 允许下级部门继承
                    // 通过祖籍列表精确分段匹配下级部门（祖籍串首尾带逗号，动态拼接",id,"后contains精确匹配）
                    // ancestors 列需一并转为字符串表达式：列取库内排序规则（如 utf8mb4_general_ci），而 CAST 结果取连接排序规则（如 utf8mb4_0900_ai_ci），
                    // 两者直接 LIKE 会报 Illegal mix of collations，故两侧统一为同一来源的字符串表达式
                    dept.ancestors().asAny().toStr().contains(dept.expression().constant(",").concat(deptRes.deptId().toStr()).concat(","));
                })
                .leftJoin(SysPostDeptEntity.class, (_, _, _, dept, postDept) -> postDept.deptId().eq(dept.id()))
                .leftJoin(SysPostEntity.class, (_, _, _, _, postDept, post) -> postDept.postId().eq(post.id()))
                .leftJoin(SysUserPostEntity.class, (_, _, _, _, _, post, userPost) -> userPost.postId().eq(post.id()))
                .leftJoin(SysUserEntity.class, (_, _, _, _, _, _, userPost, user) -> userPost.userId().eq(user.id()))
                .where((_, deptRes, _, _, _, _, userPost, user) -> {
                    deptRes.or(() -> {
                        deptRes.resId().eq(resId);
                        deptRes.and(() -> {
                            deptRes.resId().in(parentResIds);
                            deptRes.includeSub().eq(true);
                        });
                    });
                    userPost.mainPost().eq(true);// 主岗位
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                })
                .select((res, deptRes, parentDept, dept, _, post, _, user) -> Select.of(ResUser.class, user.id(), user.account(),
                        user.name(), deptRes.resId(), user.expression().stringFormat("资源[{0}] ⇒ 部门[{1}] ⇒ 被继承 ⇒ 部门[{2}] ⇒ 主岗位[{3}] ⇒ 用户[{4},{5}]",
                                res.name(), parentDept.name(), dept.name(), post.name(), user.account(), user.name()).as(ResUser.Fields.sourceName),
                        user.expression().constant(true).as(ResUser.Fields.enable)))
                .toList();
        resParentDeptUserList.forEach(resUser -> {
            if (parentResIds.contains(resUser.getResId())) {
                resUser.setSourceName("资源[" + resEntity.getName() + "] ⇒ 上级" + resUser.getSourceName());
            }
        });
        addToUserList(resParentDeptUserList, result, disabledUsers);
        // 资源->角色->用户
        var resRoleUserList = db.queryable(SysUserEntity.class)
                .leftJoin(SysUserRoleEntity.class, (user, userRole) -> user.id().eq(userRole.userId()))
                .leftJoin(SysRoleEntity.class, (_, userRole, role) -> userRole.roleId().eq(role.id()))
                .leftJoin(SysRoleResEntity.class, (_, _, role, roleRes) -> roleRes.roleId().eq(role.id()))
                .leftJoin(SysResEntity.class, (_, _, _, roleRes, res) -> roleRes.resId().eq(res.id()))
                .where((user, _, _, roleRes, _) -> {
                    roleRes.or(() -> {
                        roleRes.resId().eq(resId);
                        roleRes.and(() -> {
                            roleRes.resId().in(parentResIds);
                            roleRes.includeSub().eq(true);
                        });
                    });
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                })
                .select((user, _, role, roleRes, res) -> Select.of(ResUser.class, user.id(), user.account(),
                        user.name(), roleRes.resId(), user.expression().stringFormat("资源[{0}] ⇒ 角色[{1}] ⇒ 用户[{2},{3}]",
                                res.name(), role.name(), user.account(), user.name()).as(ResUser.Fields.sourceName),
                        user.expression().constant(true).as(ResUser.Fields.enable)))
                .toList();
        resRoleUserList.forEach(resUser -> {
            if (parentResIds.contains(resUser.getResId())) {
                resUser.setSourceName("资源[" + resEntity.getName() + "] ⇒ 上级" + resUser.getSourceName());
            }
        });
        addToUserList(resRoleUserList, result, disabledUsers);
        // 资源->角色->岗位->用户
        var resRolePostUserList = db.queryable(SysUserEntity.class)
                .leftJoin(SysUserPostEntity.class, (user, userPost) -> userPost.userId().eq(user.id()))
                .leftJoin(SysPostEntity.class, (_, userPost, post) -> userPost.postId().eq(post.id()))
                .leftJoin(SysPostRoleEntity.class, (_, _, post, postRole) -> postRole.postId().eq(post.id()))
                .leftJoin(SysRoleEntity.class, (_, _, _, postRole, role) -> postRole.roleId().eq(role.id()))
                .leftJoin(SysRoleResEntity.class, (_, _, _, _, role, roleRes) -> roleRes.roleId().eq(role.id()))
                .leftJoin(SysResEntity.class, (_, _, _, _, _, roleRes, res) -> roleRes.resId().eq(res.id()))
                .where((user, _, _, _, _, roleRes, _) -> {
                    roleRes.or(() -> {
                        roleRes.resId().eq(resId);
                        roleRes.and(() -> {
                            roleRes.resId().in(parentResIds);
                            roleRes.includeSub().eq(true);
                        });
                    });
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                })
                .select((user, _, post, _, role, roleRes, res) -> Select.of(ResUser.class, user.id(), user.account(),
                        user.name(), roleRes.resId(), user.expression().stringFormat("资源[{0}] ⇒ 角色[{1}] ⇒ 岗位[{2}] ⇒ 用户[{3},{4}]",
                                res.name(), role.name(), post.name(), user.account(), user.name()).as(ResUser.Fields.sourceName),
                        user.expression().constant(true).as(ResUser.Fields.enable)))
                .toList();
        resRolePostUserList.forEach(resUser -> {
            if (parentResIds.contains(resUser.getResId())) {
                resUser.setSourceName("资源[" + resEntity.getName() + "] ⇒ 上级" + resUser.getSourceName());
            }
        });
        addToUserList(resRolePostUserList, result, disabledUsers);
        // 全局资源
        if (resEntity.getGlobal()) {
            var allUsers = db.queryable(SysUserEntity.class).where(user -> {
                if (StringUtils.isNotEmpty(query.getAccount())) {
                    user.account().like(query.getAccount());
                }
                if (StringUtils.isNotEmpty(query.getName())) {
                    user.name().like(query.getName());
                }
            }).select(user -> Select.of(ResUser.class, user.id(),
                    user.account(), user.name(), user.expression().constant("全局资源")
                            .as(ResUser.Fields.sourceName),
                    user.expression().constant(resId).as(ResUser.Fields.resId),
                    user.expression().constant(true).as(ResUser.Fields.enable))).toList();
            addToUserList(allUsers, result, disabledUsers);
        }
        // 管理员有所有资源的访问权限
        var adminUserList = db.queryable(SysUserEntity.class).where(user -> {
            user.compAdmin().eq(true);
            if (StringUtils.isNotEmpty(query.getAccount())) {
                user.account().like(query.getAccount());
            }
            if (StringUtils.isNotEmpty(query.getName())) {
                user.name().like(query.getName());
            }
        }).select(user -> Select.of(ResUser.class, user.id(),
                user.account(), user.name(), user.expression().constant("管理员")
                .as(ResUser.Fields.sourceName),
                user.expression().constant(resId).as(ResUser.Fields.resId),
                user.expression().constant(true).as(ResUser.Fields.enable))).toList();
        addToUserList(adminUserList, result, disabledUsers);
        result.addAll(disabledUsers);
        if (query.getEnable() != null) {
            result = result.stream().filter(user -> user.getEnable().equals(query.getEnable())).toList();
        }
        int startIndex = (query.getPageNum() - 1) * query.getPageSize();
        if (startIndex > result.size()) {
            throw new ArgumentException("分页参数错误，超出当前数据量");
        }
        int endIndex = startIndex + query.getPageSize();
        if (endIndex > result.size()) {
            endIndex = result.size();
        }
        return new DefaultPageResult<>(result.size(), result.subList(startIndex, endIndex));
    }

    /**
     * 新增资源
     *
     * @param dto 资源
     */
    @Override
    @Lock(value = LockKey.RES_EDIT, name = businessName)
    public void addOrUpdate(SysResDTO dto) {
        // 验证数据（@NotBlank @NotNull等注解）
        ValidUtils.checkNotNull(dto);
        if (dto.getParentId() != null && !query(res -> res.id().eq(dto.getParentId())).any()) {
            throw new ArgumentException("上级资源ID[" + dto.getParentId() + "]不存在");
        }
        var entity = dto.toEntity();
        if (entity.getId() == null) {
            // 新增数据的校验逻辑
            if (query(res -> res.code().eq(entity.getCode())).any()) {
                throw new ArgumentException("资源编码[" + entity.getCode() + "]已存在");
            }
            entity.setId(IdUtils.getId());
            // 设置祖籍列表
            setAncestors(entity);
            insert(entity);
        } else {
            // 更新数据的校验逻辑
            var dbId = query(res -> res.code().eq(entity.getCode())).selectColumn(res -> res.id()).firstOrNull();
            if (dbId != null && !dbId.equals(entity.getId())) {
                throw new ArgumentException("资源编码[" + entity.getCode() + "]已存在");
            }
            // 设置祖籍列表
            setAncestors(entity);
            update(entity);
        }
    }

    /**
     * 删除资源
     *
     * @param ids 资源id列表
     */
    @Override
    @Lock(value = LockKey.RES_EDIT, name = businessName)
    @Transaction
    public void delete(List<Long> ids) {
        if (ListUtils.isNotEmpty(ids)) {
            // 查询资源列表及其所有子资源的id列表
            var list = query(res -> res.or(() -> {
                ids.forEach(id -> {
                    if (id != null) {
                        //祖籍串首尾带逗号，like(",id,")精确分段匹配
                        res.ancestors().like("," + id + ",");
                    }
                });
                res.id().in(ids);
            })).selectColumn(res -> res.id()).toList();
            deleteByIds(list);
            // 删除待删除资源id与其他数据的关联表
            // 岗位与资源
            db.deletable(SysPostResEntity.class).
                    where(postRes -> postRes.resId().in(list)).executeRows();
            // 角色与资源
            db.deletable(SysRoleResEntity.class).
                    where(roleRes -> roleRes.resId().in(list)).executeRows();
            // 用户与资源
            db.deletable(SysUserResEntity.class).
                    where(userRes -> userRes.resId().in(list)).executeRows();
        }
    }

    @Override
    public void changeGlobal(@NotNull(message = "资源ID不能为空") Long id,
                             @NotNull(message = "是否全局资源不能为空") Boolean global) {
        updatable()
                .setColumns(res -> res.global().set(global))
                .where(res -> res.id().eq(id))
                .executeRows();
    }

    @Override
    public void changeStatus(@NotNull(message = "资源ID不能为空") Long id, @NotNull(message = "是否禁用不能为空") Boolean enable) {
        var entity = queryById(id);
        if (entity == null) {
            throw new ResNotFoundException(id);
        }
        updatable()
                .setColumns(res -> res.enable().set(enable))
                .where(res -> res.or(() -> {
                    res.id().eq(id);
                    //所有子资源（祖籍串首尾带逗号，like(",id,")精确分段匹配）
                    res.ancestors().like("," + id + ",");
                }))
                .executeRows();
    }

    @Override
    public void operate(@NotNull(message = "用户id不能为空") Long userId,
                        @NotNull(message = "资源ID不能为空") Long resId,
                        @NotNull(message = "权限操作类型不能为空") PermOpType type, Boolean includeSub) {
        if (type == PermOpType.PROHIBIT) {// 禁用某个菜单的权限
            AssertUtils.notNull(includeSub, "是否包含下级不能为空");
            db.deletable(SysUserResEntity.class).where(userRes -> {
                userRes.userId().eq(userId);
                userRes.resId().eq(resId);
            }).executeRows();
            var entity = new SysUserResEntity();
            entity.setUserId(userId);
            entity.setResId(resId);
            entity.setType(UserResType.PROHIBIT);// 禁用权限
            entity.setIncludeSub(includeSub);
            db.insertable(entity).executeRows();
        } else if (type == PermOpType.CANCEL_PROHIBIT) {// 取消对于某个菜单的权限禁用
            db.deletable(SysUserResEntity.class).where(userRes -> {
                userRes.userId().eq(userId);
                userRes.resId().eq(resId);
                userRes.type().eq(UserResType.PROHIBIT);
            }).executeRows();
        } else if (type == PermOpType.AUTHORIZE) {// 授予某个菜单的权限
            AssertUtils.notNull(includeSub, "是否包含下级不能为空");
            var entity = db.queryable(SysUserResEntity.class).where(userRes -> {
                userRes.userId().eq(userId);
                userRes.resId().eq(resId);
                userRes.type().eq(UserResType.AUTHORIZE);
            }).firstOrNull();
            if (entity == null) {
                entity = new SysUserResEntity();
                entity.setUserId(userId);
                entity.setResId(resId);
                entity.setType(UserResType.AUTHORIZE);
                entity.setIncludeSub(includeSub);
                db.insertable(entity).executeRows();
            } else {
                entity.setIncludeSub(includeSub);
                db.updatable(entity).executeRows();
            }
        } else {
            throw new ArgumentException("未知的操作类型");
        }
    }

    /**
     * 将带有包含下级属性的资源的所有下级找出
     *
     * @param allResList 所有资源列表
     * @param list       带有包含下级属性的资源列表
     * @return 所有下级资源列表
     */
    protected List<SysResDTO> getSubList(List<SysResEntity> allResList, List<SysResDTO> list) {
        var result = new ArrayList<SysResDTO>();
        list.stream().filter(SysResDTO::getIncludeSub).forEach(resDTO -> {
            var idStr = resDTO.getId().toString();
            //祖籍串首尾带逗号，contains(",id,")精确分段匹配
            var resList = allResList.stream().filter(i -> i.getAncestors() != null && i.getAncestors().contains("," + idStr + ","))
                    .map(i -> BeanUtils.copyProperties(i, SysResDTO.class)).toList();
            resList.forEach(item -> {
                item.setSourceName(resDTO.getSourceName() + " ⇒ 下级资源[" + item.getName() + "]");
                if (result.stream().noneMatch(i -> i.getId().equals(item.getId()))) {
                    result.add(item);
                }
            });
        });
        return result;
    }

    protected void setResFrom(List<SysResDTO> list) {
        if (list != null) {
            list.forEach(res -> {
                if (res.getAllSource() == null) {
                    res.setAllSource(new ArrayList<>());
                }
                if (res.getSourceName() != null) {
                    res.getAllSource().add(res.getSourceName());
                }
            });
        }
    }

    protected void setUserFrom(List<ResUser> list) {
        if (list != null) {
            list.forEach(res -> {
                if (res.getAllSource() == null) {
                    res.setAllSource(new ArrayList<>());
                }
                if (res.getSourceName() != null) {
                    res.getAllSource().add(res.getSourceName());
                }
            });
        }
    }

    protected void addToResList(List<SysResDTO> from, List<SysResDTO> to, List<Long> toDel) {
        if (from == null || to == null) {
            return;
        }
        from.stream().filter(i -> !toDel.contains(i.getId())).toList().forEach(res -> {
            if (res.getAllSource() == null) {
                res.setAllSource(new ArrayList<>());
            }
            // 先找数组中是否已经有了该资源
            var resTo = to.stream().filter(o -> o.getId().equals(res.getId())).findFirst().orElse(null);
            if (resTo == null) {// 没有则添加
                to.add(res);
            } else {// 已有则增加权限来源
                if (resTo.getAllSource() == null) {
                    resTo.setAllSource(new ArrayList<>());
                }
                var listToAdd = res.getAllSource().stream().filter(i -> !resTo.getAllSource().contains(i)).toList();
                resTo.getAllSource().addAll(listToAdd);
            }
        });
    }

    /**
     * 将某个来源的用户列表添加到最终的用户列表中
     * 排除取消权限的，若有多个来源的则合并，权限来源字段体现其多个来源
     *
     * @param from  某个来源的用户列表
     * @param to    最终的用户列表
     * @param toDel 待取消权限的用户ID列表
     */
    protected <T extends ResUser> void addToUserList(List<T> from, List<ResUser> to, List<ResUser> toDel) {
        from.stream().filter(i -> toDel.stream().noneMatch(o -> i.getId().equals(o.getId()))).toList().forEach(user -> {
            if (user.getAllSource() == null) {
                user.setAllSource(new ArrayList<>());
            }
            // 先找数组中是否已经有了该用户
            var resUser = to.stream().filter(o -> o.getId().equals(user.getId())).findFirst().orElse(null);
            if (resUser == null) {// 没有则添加
                user.getAllSource().add(user.getSourceName());
                to.add(user);
            } else {// 已有则增加权限来源
                if (resUser.getAllSource() == null) {
                    resUser.setAllSource(new ArrayList<>());
                }
                if (!resUser.getAllSource().contains(user.getSourceName())) {
                    resUser.getAllSource().add(user.getSourceName());
                }
            }
        });
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysResEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
