package com.openloom.core.domain.role;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import com.openloom.core.domain.user.Gender;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;
import java.util.List;

import static com.easy.query.core.annotation.EasyWhereCondition.Condition.*;

@EqualsAndHashCode(callSuper = true)
@Data
public class RoleUserQuery extends SortPageInfo {
    @NotNull(message = "角色ID不能为空")
    private Long roleId;
    @EasyWhereCondition(type = LIKE)
    private String account;
    @EasyWhereCondition(type = LIKE)
    private String name;
    @EasyWhereCondition(type = LIKE)
    private String email;
    @EasyWhereCondition(type = LIKE)
    private String phone;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Gender gender;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> overdueTime;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean enable;
}
