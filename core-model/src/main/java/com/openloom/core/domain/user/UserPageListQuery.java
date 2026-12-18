package com.openloom.core.domain.user;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户管理页面前端提交的查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class UserPageListQuery extends SortPageInfo implements UserSortQuery {
    private List<Long> ids;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String account;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String name;
    private String userName;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String phone;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String email;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Gender gender;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String personType;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean aduser;
    private Boolean admin;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> overdueTime;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean enable;
    private Long compId;
    private Long postId;
    private List<Long> postIds;
    private Long deptId;
    private List<Long> deptIds;
    /** 角色ID列表（命中任一即匹配，与岗位/部门条件同时配置时取交集） */
    private List<Long> roleIds;
    private Boolean allowDisabledUser;
    //是否包含下级（包括岗位的下级与部门的下级，为null则包括）
    private Boolean includeSub;
}
