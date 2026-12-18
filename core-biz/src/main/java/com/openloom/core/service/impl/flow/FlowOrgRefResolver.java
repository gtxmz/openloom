package com.openloom.core.service.impl.flow;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.dept.IDeptService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.post.IPostService;
import com.openloom.core.service.user.IUserService;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 工作流组织引用解析器：把流程定义中保存的组织业务键（角色/岗位/部门编码、人员账号）
 * 按当前环境解析为本地主键。工作流内容只保存环境无关的业务键，运行时解析统一经此类；
 * 解析不到的键按空集合返回（不抛错），由调用方决定容错策略
 */
@Component
@Valid
@Slf4j
public class FlowOrgRefResolver {
    @Inject
    private IPermService permService;
    @Inject
    private IPostService postService;
    @Inject
    private IDeptService deptService;
    @Inject
    private IUserService userService;

    /**
     * 角色编码→角色ID（当前环境；失效编码忽略）
     *
     * @param roleCodes 角色编码集合（可为null/空）
     * @return 角色ID列表（无有效编码时为空列表）
     */
    public List<Long> roleIds(Collection<String> roleCodes) {
        var codes = nonEmpty(roleCodes);
        if (codes.isEmpty()) {
            return List.of();
        }
        return permService.getRoleIdsByCodes(codes);
    }

    /**
     * 岗位编码→岗位ID（当前环境；失效编码忽略）
     *
     * @param postCodes 岗位编码集合（可为null/空）
     * @return 岗位ID列表（无有效编码时为空列表）
     */
    public List<Long> postIds(Collection<String> postCodes) {
        var codes = nonEmpty(postCodes);
        if (codes.isEmpty()) {
            return List.of();
        }
        return postService.getListByCodes(codes).stream().map(post -> post.getId()).toList();
    }

    /**
     * 部门编码→部门ID（当前环境；失效编码忽略）
     *
     * @param deptCodes 部门编码集合（可为null/空）
     * @return 部门ID列表（无有效编码时为空列表）
     */
    public List<Long> deptIds(Collection<String> deptCodes) {
        var codes = nonEmpty(deptCodes);
        if (codes.isEmpty()) {
            return List.of();
        }
        return deptService.getListByCodes(codes).stream().map(dept -> dept.getId()).toList();
    }

    /**
     * 人员账号→用户ID（当前环境；账号匹配忽略大小写，失效账号忽略）
     *
     * @param accounts 人员账号集合（可为null/空）
     * @return 用户ID列表（无有效账号时为空列表）
     */
    public List<Long> userIds(Collection<String> accounts) {
        var codes = nonEmpty(accounts);
        if (codes.isEmpty()) {
            return List.of();
        }
        return userService.getListByAccounts(codes).stream().map(user -> user.getId()).toList();
    }

    /**
     * 过滤空串并去首尾空白（保持配置顺序）
     *
     * @param values 业务键集合（可为null）
     * @return 有效业务键列表（无有效项时为空列表）
     */
    private static List<String> nonEmpty(Collection<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        var result = new ArrayList<String>();
        for (var value : values) {
            if (StringUtils.isNotEmpty(value)) {
                result.add(value.trim());
            }
        }
        return result;
    }
}
