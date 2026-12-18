package com.openloom.core.domain.post;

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
public class SysPostDTO {
    @TreeId
    private Long id;
    @TreeParentId
    private Long parentId;
    @NotBlank(message = "岗位编码不能为空")
    @Length(max = 20, message = "岗位编码长度不能超过20个字符")
    private String code;
    @NotBlank(message = "岗位名称不能为空")
    @Length(max = 255, message = "岗位名称长度不能超过255个字符")
    private String name;
    @NotNull(message = "岗位类型不能为空")
    private PostType type;
    @NotNull(message = "岗位排序不能为空")
    private Integer sort;
    private String remark;
    private Boolean enable;
    @TreeChildrenList
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private List<SysPostDTO> children;
    @ColumnIgnore
    @NotNull(message = "岗位对应部门不能为空")
    private Long dept;
    @ColumnIgnore
    private List<Long> menuList;
    @ColumnIgnore
    private List<Long> roleList;
    @ColumnIgnore
    private List<Long> resList;
    @ColumnIgnore
    private List<Long> resIncludeSubList;

    public SysPostEntity toEntity() {
        return BeanUtils.copyProperties(this, SysPostEntity.class);
    }
}
