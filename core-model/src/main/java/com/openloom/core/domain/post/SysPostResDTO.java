package com.openloom.core.domain.post;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

import java.util.List;

@Data
public class SysPostResDTO {
    @TreeId
    private Long id;
    @NotBlank(message = "资源编码不能为空")
    private String code;
    @TreeParentId
    private Long parentId;
    @Column("name")
    @NotBlank(message = "资源名称不能为空")
    private String label;
    private Boolean includeSub;
    @TreeChildrenList
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private List<SysPostResDTO> children;
}
