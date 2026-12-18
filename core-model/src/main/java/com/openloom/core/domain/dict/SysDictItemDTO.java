package com.openloom.core.domain.dict;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

@Data
public class SysDictItemDTO {
    @TreeId
    private Long id;
    @NotNull(message = "字典ID不能为空")
    private Long dictId;
    @NotBlank(message = "字典项值不能为空")
    private String value;
    @NotBlank(message = "字典项名称不能为空")
    private String name;
    @TreeParentId
    private Long parentId;
    @NotNull(message = "字典项排序不能为空")
    private Integer sort;
    @NotNull(message = "字典项启用状态不能为空")
    private Boolean enable;
    @TreeChildrenList
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private List<SysDictItemDTO> children;

    public SysDictItemEntity toEntity() {
        var entity = new SysDictItemEntity();
        entity.setId(id);
        entity.setDictId(dictId);
        entity.setValue(value);
        entity.setName(name);
        entity.setParentId(parentId);
        entity.setSort(sort);
        entity.setEnable(enable);
        return entity;
    }
}
