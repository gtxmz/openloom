package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.Sort;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 查询脚本分页查询条件。
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class BizQueryScriptPageSortQuery extends Sort {
    /**
     * 页码
     */
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    /**
     * 每页行数
     */
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
    /**
     * 所属业务（等值过滤）
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long businessId;
    /**
     * 脚本类型（等值过滤）
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String scene;
    /**
     * 状态（等值过滤）
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String status;
    /**
     * 名称关键字（模糊匹配）
     * <p>不标 @EasyWhereCondition：关键字不是实体列名，若交给 whereObject 会生成不存在的列条件，
     * 故在服务内按 name like 手工拼接。</p>
     */
    private String keyword;
}
