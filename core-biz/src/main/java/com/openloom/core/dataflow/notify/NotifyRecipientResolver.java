package com.openloom.core.dataflow.notify;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.post.SysPostDeptEntity;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.domain.user.SysUserPostEntity;
import com.openloom.core.domain.user.SysUserRoleEntity;
import com.openloom.core.domain.user.UserListQuery;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.utils.DbUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 通知接收人解析：把「用户 / 部门（含子部门）/ 角色 / 岗位」配置展开为平台账号列表。
 * <p>各类别分别查询用户集合：OR 取并集（或），AND 取交集（且）；最终经用户服务按有效用户口径过滤后输出账号。</p>
 *
 * @since 0.0.1
 */
@Component
public class NotifyRecipientResolver {
    /**
     * 用户服务
     */
    @Inject
    private IUserService userService;

    /**
     * 解析接收账号
     *
     * @param recipients 接收人配置：{@code {matchMode: "OR|AND", users: [], depts: [], roles: [], posts: []}}
     * @return 账号列表（去重、忽略停用/过期用户）
     * @throws BusinessException 未配置任何接收人时
     */
    public List<String> resolve(Map<String, Object> recipients) {
        AssertUtils.notNull(recipients, "通知节点未配置接收人");
        boolean and = "AND".equalsIgnoreCase(text(recipients.get("matchMode")));
        List<Long> userIds = longList(recipients.get("users"));
        List<Long> deptIds = longList(recipients.get("depts"));
        List<Long> roleIds = longList(recipients.get("roles"));
        List<Long> postIds = longList(recipients.get("posts"));
        List<Set<Long>> groups = new ArrayList<>();
        if (!userIds.isEmpty()) {
            groups.add(new LinkedHashSet<>(userIds));
        }
        if (!roleIds.isEmpty()) {
            groups.add(new LinkedHashSet<>(userIdsOfRoles(roleIds)));
        }
        if (!postIds.isEmpty()) {
            groups.add(new LinkedHashSet<>(userIdsOfPosts(postIds)));
        }
        if (!deptIds.isEmpty()) {
            groups.add(new LinkedHashSet<>(userIdsOfDepts(deptIds)));
        }
        if (groups.isEmpty()) {
            throw new BusinessException("通知节点未配置接收人（用户/部门/角色/岗位至少配置一类）");
        }
        Set<Long> merged = and ? intersect(groups) : union(groups);
        if (merged.isEmpty()) {
            return List.of();
        }
        UserListQuery query = new UserListQuery();
        query.setIds(List.copyOf(merged));
        return userService.getSimpleList(query).stream()
                .map(SimpleSysUserDTO::getAccount)
                .filter(account -> account != null && !account.isBlank())
                .distinct()
                .toList();
    }

    /**
     * 角色关联用户
     *
     * @param roleIds 角色ID
     * @return 用户ID
     */
    private List<Long> userIdsOfRoles(List<Long> roleIds) {
        return DbUtils.getEasyEntityQuery().queryable(SysUserRoleEntity.class)
                .where(userRole -> userRole.roleId().in(roleIds))
                .selectColumn(userRole -> userRole.userId()).toList();
    }

    /**
     * 岗位关联用户
     *
     * @param postIds 岗位ID
     * @return 用户ID
     */
    private List<Long> userIdsOfPosts(Collection<Long> postIds) {
        if (postIds.isEmpty()) {
            return List.of();
        }
        return DbUtils.getEasyEntityQuery().queryable(SysUserPostEntity.class)
                .where(userPost -> userPost.postId().in(postIds))
                .selectColumn(userPost -> userPost.userId()).toList();
    }

    /**
     * 部门关联用户（含子部门）
     *
     * @param deptIds 部门ID
     * @return 用户ID
     */
    private List<Long> userIdsOfDepts(List<Long> deptIds) {
        var entityQuery = DbUtils.getEasyEntityQuery();
        List<Long> allDeptIds = entityQuery.queryable(SysDeptEntity.class)
                .where(dept -> dept.or(() -> {
                    dept.id().in(deptIds);
                    for (Long deptId : deptIds) {
                        //祖籍串首尾带逗号，like(",id,")精确分段匹配子部门
                        dept.ancestors().like("," + deptId + ",");
                    }
                }))
                .select(dept -> dept.id()).toList();
        if (allDeptIds.isEmpty()) {
            return List.of();
        }
        List<Long> postIds = entityQuery.queryable(SysPostDeptEntity.class)
                .where(postDept -> postDept.deptId().in(allDeptIds))
                .selectColumn(postDept -> postDept.postId()).toList();
        return userIdsOfPosts(postIds);
    }

    /**
     * 并集
     *
     * @param groups 用户集合
     * @return 并集
     */
    private Set<Long> union(List<Set<Long>> groups) {
        Set<Long> result = new LinkedHashSet<>();
        for (Set<Long> group : groups) {
            result.addAll(group);
        }
        return result;
    }

    /**
     * 交集
     *
     * @param groups 用户集合
     * @return 交集
     */
    private Set<Long> intersect(List<Set<Long>> groups) {
        Set<Long> result = new LinkedHashSet<>(groups.getFirst());
        for (int i = 1; i < groups.size() && !result.isEmpty(); i++) {
            result.retainAll(groups.get(i));
        }
        return result;
    }

    /**
     * 解析 ID 列表（兼容数字/字符串元素）
     *
     * @param raw 原始值
     * @return ID 列表
     */
    private List<Long> longList(Object raw) {
        List<Long> list = new ArrayList<>();
        if (raw instanceof Collection<?> collection) {
            for (Object item : collection) {
                Long id = toLong(item);
                if (id != null) {
                    list.add(id);
                }
            }
        } else if (raw instanceof String text) {
            for (String part : text.split("[,，\\s]+")) {
                Long id = toLong(part);
                if (id != null) {
                    list.add(id);
                }
            }
        }
        return list;
    }

    /**
     * 单值转 Long
     *
     * @param value 原始值
     * @return Long，非法为空
     */
    private Long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        String text = value == null ? "" : String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 读取文本（去空白）
     *
     * @param value 原始值
     * @return 文本，空值为空串
     */
    private String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
