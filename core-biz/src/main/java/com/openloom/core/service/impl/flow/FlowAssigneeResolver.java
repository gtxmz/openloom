package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.definition.FlowConditionVars.UserProfile;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.post.SysPostDeptEntity;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.SysUserPostEntity;
import com.openloom.core.domain.user.SysUserRoleEntity;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IUserService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 人工节点审批人解析器：按节点配置的审批人来源（上级/模型字段/自定义/由上一节点指定）解析出实际办理人集合。
 * 上级口径：直接读人员档案 sys_user.parent_user_id（需要由 人员信息管理系统 自动维护或手工维护，不依赖岗位/部门主管链）
 */
@Component
@Valid
@XSlf4j
public class FlowAssigneeResolver extends BaseService<SysDeptEntity, com.openloom.core.domain.dept.proxy.SysDeptEntityProxy> {
    @Inject
    private IBizDataService bizDataService;

    @Inject
    private IUserService userService;

    @Inject
    private IPermService permService;

    @Inject
    private FlowOrgRefResolver orgRefResolver;

    /**
     * 解析人工节点的审批人集合（已去重、已过滤停用用户）
     *
     * @param props     人工节点属性（不为null）
     * @param instance  流程实例（模型字段审批人需读业务数据）
     * @param prevActor 上一动作人（首个到达的人工节点=发起人；上级审批取该人档案中的上级用户ID）
     * @param presetIds 上一节点提交时预指定的用户ID（仅 assigneeType=prev 使用；可为null/空）
     * @param nodeName  人工节点名称（prev 范围越界报错定位用）
     * @return 审批人用户ID列表；解析为空时由引擎按节点「未匹配到人员的操作」配置跳过或报错（可能为空列表）
     */
    public List<Long> resolve(FlowNodeProps.Manual props, SysFlowInstanceEntity instance, Long prevActor,
                              List<Long> presetIds, String nodeName) {
        List<Long> ids;
        var type = StringUtils.isEmpty(props.getAssigneeType()) ? FlowConst.ASSIGNEE_TYPE_CUSTOM : props.getAssigneeType();
        switch (type) {
            case FlowConst.ASSIGNEE_TYPE_LEVEL ->
                    ids = resolveLevel(prevActor != null ? prevActor : instance.getInitiatorId());
            case FlowConst.ASSIGNEE_TYPE_MODEL -> ids = resolveModel(props, instance);
            case FlowConst.ASSIGNEE_TYPE_PREV -> {
                ids = resolvePreset(props, presetIds);
                //先按单双选截断、后校验范围：单选节点多传的后续人员不参与校验
                assertWithinScope(props.getPrevAssigneeScope(), ids, nodeName);
            }
            default -> ids = resolveCustom(props);
        }
        return filterEnabled(ids);
    }

    /**
     * 预指定审批人：取上一节点提交时随请求携带的该节点用户ID列表（一次性消费，不落库）。
     * 节点未开启「允许指定多人」时仅保留首个（与前端弹窗口径双保险）；无预置时返回空，
     * 由引擎按该节点「未匹配到人员的操作」配置处理
     *
     * @param props     人工节点属性
     * @param presetIds 预指定用户ID列表（可为null/空）
     * @return 用户ID列表（未过滤停用用户，由 {@link #resolve} 统一过滤）
     */
    private List<Long> resolvePreset(FlowNodeProps.Manual props, List<Long> presetIds) {
        if (ListUtils.isEmpty(presetIds)) {
            return List.of();
        }
        if (Boolean.TRUE.equals(props.getAllowMultiple())) {
            return presetIds;
        }
        return List.of(presetIds.getFirst());
    }

    /**
     * 校验预指定审批人是否落在节点配置的人员范围内（角色/岗位/部门交集口径、岗位/部门含下级；
     * 与人员选择器过滤共用同一查询构建器，保证「能选=能提」）。范围未配置或预置为空时不校验；
     * 越界即抛错令本次提交整体回滚（事务回滚、任务不推进、无通知）
     *
     * @param scope    人员范围配置（可为null=不限制）
     * @param userIds  预指定用户ID列表（已按单双选截断）
     * @param nodeName 人工节点名称（错误信息定位）
     */
    private void assertWithinScope(FlowNodeProps.PrevAssigneeScope scope, List<Long> userIds, String nodeName) {
        if (scope == null || !scope.hasAny() || ListUtils.isEmpty(userIds)) {
            return;
        }
        var matched = userService.matchUserScope(userIds,
                orgRefResolver.roleIds(parseKeyList(scope.getRoleCodes())),
                orgRefResolver.postIds(parseKeyList(scope.getPostCodes())),
                orgRefResolver.deptIds(parseKeyList(scope.getDeptCodes())));
        var outsideIds = userIds.stream().filter(id -> !matched.contains(id)).toList();
        if (ListUtils.isEmpty(outsideIds)) {
            return;
        }
        //越界人姓名（查不到时降级为用户ID展示）
        var nameMap = userService.getByIds(outsideIds, null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, u -> u.getName() + "(" + u.getAccount() + ")", (a, b) -> a));
        var names = outsideIds.stream()
                .map(id -> nameMap.getOrDefault(id, "用户ID[" + id + "]"))
                .collect(Collectors.joining("、"));
        throw new BusinessException("人工节点[" + nodeName + "]指定的处理人[" + names + "]不在该节点的人员范围内（角色/部门/岗位），请重新选择");
    }

    /**
     * 上级审批：读人员档案中的上级用户ID（无上级表示已到顶，如董事长，解析为空列表由引擎按空匹配策略处理）
     *
     * @param actor 上一动作人用户ID（不为null）
     * @return 上级用户ID列表（0或1个）
     */
    private List<Long> resolveLevel(Long actor) {
        var parentId = parentUserId(actor);
        return parentId == null ? List.of() : List.of(parentId);
    }

    /**
     * 读取人员档案的上级用户ID（不做启用/租户校验，原样返回档案值）
     *
     * @param userId 用户ID（可为null）
     * @return 上级用户ID；无上级或用户不存在时为null
     */
    public Long parentUserId(Long userId) {
        if (userId == null) {
            return null;
        }
        var user = db.queryable(SysUserEntity.class).whereById(userId).firstOrNull();
        return user == null ? null : user.getParentUserId();
    }

    /**
     * 读取人员档案的审批等级（数值越大级别越高）
     *
     * @param userId 用户ID（可为null）
     * @return 审批等级；用户不存在或未维护时为0
     */
    public int approvalLevelOf(Long userId) {
        if (userId == null) {
            return 0;
        }
        var user = db.queryable(SysUserEntity.class).whereById(userId).firstOrNull();
        return user == null || user.getApprovalLevel() == null ? 0 : user.getApprovalLevel();
    }

    /**
     * 读取可用的上级用户ID：上级存在、启用、同租户才返回，否则视为已到顶
     *
     * @param userId 用户ID（可为null）
     * @return 可用的上级用户ID；无上级/上级不可用时为null
     */
    public Long usableParentUserId(Long userId) {
        var parentId = parentUserId(userId);
        if (parentId == null) {
            return null;
        }
        return filterEnabled(List.of(parentId)).isEmpty() ? null : parentId;
    }

    /**
     * 条件路由用的用户档案快照：账号/等级/上级/角色编码一次查出，供条件求值与提交前探测复用。
     * 角色编码复用权限服务的权威口径（人员直连 + 岗位关联 + 全局角色，仅启用角色）。
     *
     * @param userId 用户ID（可为null）
     * @return 档案；用户不存在时 id 保留原值、grade=0、其余为空（不抛错）
     */
    public UserProfile conditionProfile(Long userId) {
        if (userId == null) {
            return new UserProfile(null, 0, null, null, List.of());
        }
        var user = db.queryable(SysUserEntity.class).whereById(userId).firstOrNull();
        if (user == null) {
            return new UserProfile(userId, 0, null, null, List.of());
        }
        return new UserProfile(userId,
                user.getApprovalLevel() == null ? 0 : user.getApprovalLevel(),
                user.getParentUserId(), user.getAccount(), permService.getRoleCodes(userId));
    }

    /**
     * 模型字段审批人：按 modelFieldId 找到字段key，读表单取值（ID 单值 / 数组类型的 JSON 数组）；
     * 编辑流程渠道读暂存值，审批人解析与任务办理页所见一致
     *
     * @param props    人工节点属性（modelFieldId不为空）
     * @param instance 流程实例（定位业务数据行）
     * @return 用户ID列表（字段无值时为空）
     */
    private List<Long> resolveModel(FlowNodeProps.Manual props, SysFlowInstanceEntity instance) {
        if (StringUtils.isEmpty(props.getModelFieldId())) {
            return List.of();
        }
        long fieldId;
        try {
            fieldId = Long.parseLong(props.getModelFieldId());
        } catch (NumberFormatException e) {
            return List.of();
        }
        var field = db.queryable(SysBizDataModelFieldEntity.class).whereById(fieldId).firstOrNull();
        if (field == null) {
            return List.of();
        }
        Map<String, Object> row = bizDataService.readInstanceFormData(instance.getModelId(), instance.getDataId(),
                instance.getId()).data();
        if (row == null) {
            return List.of();
        }
        return parseIdList(row.get(field.getFieldKey()));
    }

    /**
     * 自定义审批人：优先 customAssignees 四组展开，custom 缺失时兼容历史 assignees 字段（直接存的用户ID）
     *
     * @param props 人工节点属性
     * @return 用户ID列表（未过滤停用用户，由 {@link #resolve} 统一过滤）
     */
    private List<Long> resolveCustom(FlowNodeProps.Manual props) {
        var custom = props.getCustomAssignees();
        if (custom == null) {
            //历史字段兼容：assignees 直接存的用户ID
            return parseIdList(props.getAssignees());
        }
        return expandCustom(custom);
    }

    /**
     * 解析自定义成员配置为实际用户ID（人工节点审批人与抄送节点接收人共用；已过滤停用用户）
     *
     * @param custom 四组配置（角色/岗位/部门/人员；可为null）
     * @return 用户ID列表（并集去重；为null或全空时为空列表）
     */
    public List<Long> resolveCustomMembers(FlowNodeProps.CustomAssignees custom) {
        return filterEnabled(expandCustom(custom));
    }

    /**
     * 四组配置展开为用户ID集合：人员账号→用户、角色→用户、岗位→用户、部门→岗位→用户
     * （仅直接成员，不含子部门），并集去重；组织数据按当前环境的业务键解析，失效键按空集合处理
     *
     * @param custom 四组配置（可为null）
     * @return 用户ID列表（去重保序；不含停用过滤）
     */
    private List<Long> expandCustom(FlowNodeProps.CustomAssignees custom) {
        var result = new LinkedHashSet<Long>();
        if (custom == null) {
            return new ArrayList<>(result);
        }
        //人员账号→用户
        var accounts = parseKeyList(custom.getAccounts());
        if (ListUtils.isNotEmpty(accounts)) {
            result.addAll(orgRefResolver.userIds(accounts));
        }
        //角色编码→角色→用户
        var roleIds = orgRefResolver.roleIds(parseKeyList(custom.getRoleCodes()));
        if (ListUtils.isNotEmpty(roleIds)) {
            result.addAll(db.queryable(SysUserRoleEntity.class)
                    .where(ur -> ur.roleId().in(roleIds))
                    .select(ur -> ur.userId())
                    .toList());
        }
        //岗位编码→岗位→用户
        var postIds = orgRefResolver.postIds(parseKeyList(custom.getPostCodes()));
        if (ListUtils.isNotEmpty(postIds)) {
            result.addAll(db.queryable(SysUserPostEntity.class)
                    .where(up -> up.postId().in(postIds))
                    .select(up -> up.userId())
                    .toList());
        }
        //部门编码→部门→岗位→用户（仅直接成员，不含子部门）
        var deptIds = orgRefResolver.deptIds(parseKeyList(custom.getDeptCodes()));
        if (ListUtils.isNotEmpty(deptIds)) {
            var deptPostIds = db.queryable(SysPostDeptEntity.class)
                    .where(pd -> pd.deptId().in(deptIds))
                    .select(pd -> pd.postId())
                    .toList();
            if (ListUtils.isNotEmpty(deptPostIds)) {
                result.addAll(db.queryable(SysUserPostEntity.class)
                        .where(up -> up.postId().in(deptPostIds))
                        .select(up -> up.userId())
                        .toList());
            }
        }
        return new ArrayList<>(result);
    }

    /**
     * 过滤出启用状态的用户（同时限定当前租户）
     *
     * @param userIds 待过滤用户ID（可为空）
     * @return 启用用户ID列表（保持原顺序）
     */
    private List<Long> filterEnabled(List<Long> userIds) {
        if (ListUtils.isEmpty(userIds)) {
            return List.of();
        }
        var enabled = new ArrayList<Long>();
        for (var ids : ListUtils.splitList(userIds, 500)) {
            var users = db.queryable(SysUserEntity.class)
                    .where(u -> u.id().in(ids))
                    .where(u -> u.enable().eq(true))
                    .toList();
            users.stream().map(SysUserEntity::getId).forEach(enabled::add);
        }
        //保持入参顺序（审批顺序展示）
        var enabledSet = new LinkedHashSet<>(enabled);
        return userIds.stream().filter(enabledSet::contains).distinct().toList();
    }

    /**
     * 将字段值/字符串列表解析为业务键列表（兼容数组、逗号分隔字符串；空值跳过）
     *
     * @param value 待解析值（可为null）
     * @return 业务键列表
     */
    private List<String> parseKeyList(Object value) {
        var result = new ArrayList<String>();
        switch (value) {
            case null -> {
                return result;
            }
            case List<?> list -> {
                for (var item : list) {
                    result.addAll(parseKeyList(item));
                }
                return result;
            }
            default -> {
            }
        }
        var str = value.toString().trim();
        if (str.isEmpty()) {
            return result;
        }
        for (var part : str.split(",")) {
            var trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    /**
     * 将字段值/字符串列表解析为用户ID列表（兼容 Number、逗号分隔字符串、字符串列表）
     *
     * @param value 待解析值（可为null）
     * @return 解析出的ID列表（非法值跳过）
     */
    private List<Long> parseIdList(Object value) {
        var result = new ArrayList<Long>();
        switch (value) {
            case null -> {
                return result;
            }
            case Number number -> {
                result.add(number.longValue());
                return result;
            }
            case List<?> list -> {
                for (var item : list) {
                    result.addAll(parseIdList(item));
                }
                return result;
            }
            default -> {
            }
        }
        var str = value.toString().trim();
        if (str.isEmpty()) {
            return result;
        }
        for (var part : str.split(",")) {
            try {
                result.add(Long.valueOf(part.trim()));
            } catch (NumberFormatException ignored) {
                //非法ID跳过（正常由设计器/表单保证合法）
            }
        }
        return result;
    }
}
