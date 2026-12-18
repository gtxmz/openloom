package com.openloom.core.domain.dict;

import com.easy.query.core.annotation.EasyWhereCondition;
import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

@Data
public class SysDictDTO {
    private Long id;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    @NotBlank(message = "编码不能为空")
    private String code;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    @NotBlank(message = "名称不能为空")
    private String name;
    @NotNull(message = "排序不能为空")
    private Integer sort;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    @NotNull(message = "是否树形结构不能为空")
    private Boolean tree;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    @NotNull(message = "是否启用不能为空")
    private Boolean enable;
    /**
     * 是否系统内置（true 仅由种子文件导入产生，业务新增强制 false、更新不改该列）
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean system;

    public SysDictEntity toEntity() {
        SysDictEntity entity = new SysDictEntity();
        entity.setId(id);
        entity.setCode(code);
        entity.setName(name);
        entity.setSort(sort);
        entity.setTree(tree);
        entity.setEnable(enable);
        return entity;
    }
}
