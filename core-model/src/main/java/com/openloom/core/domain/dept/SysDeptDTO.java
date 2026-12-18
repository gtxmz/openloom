package com.openloom.core.domain.dept;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

@Data
public class SysDeptDTO {
    @TreeId
    private Long id;
    @TreeParentId
    private Long parentId;
    @NotBlank(message = "部门编码不能为空")
    @Length(max = 20, message = "部门编码长度不能超过20个字符")
    private String code;
    @NotBlank(message = "部门名称不能为空")
    @Length(max = 255, message = "部门名称长度不能超过255个字符")
    private String name;
    @NotNull(message = "部门类型不能为空")
    private DeptType type;
    @NotNull(message = "排序不能为空")
    private Integer sort;
    private Long leader;
    private Boolean enable;
    @ColumnIgnore
    private List<Long> menuList;
    @ColumnIgnore
    private List<Long> menuInheritList;
    @ColumnIgnore
    private List<Long> resList;
    @ColumnIgnore
    private List<Long> resIncludeSubList;
    @ColumnIgnore
    private List<Long> resInheritList;
    @TreeChildrenList
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private List<SysDeptDTO> children;

    public SysDeptEntity toEntity() {
        SysDeptEntity entity = new SysDeptEntity();
        BeanUtils.copyProperties(this, entity, true);
        return entity;
    }
}
