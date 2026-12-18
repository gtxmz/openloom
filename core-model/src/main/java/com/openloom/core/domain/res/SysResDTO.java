package com.openloom.core.domain.res;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import com.openloom.common.domain.ITreeEntity;
import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

@Data
@FieldNameConstants
public class SysResDTO implements ITreeEntity {
    @TreeId
    private Long id;
    @NotBlank(message = "资源编码不能为空")
    @Length(max = 20, message = "资源编码长度不能超过20个字符")
    private String code;
    @NotBlank(message = "资源名称不能为空")
    @Length(max = 255, message = "资源名称长度不能超过255个字符")
    private String name;
    @TreeParentId
    private Long parentId;
    @NotNull(message = "排序值不能为空")
    private Integer sort;
    @Length(max = 210, message = "资源路径长度不能超过210个字符")
    private String ancestors;
    @NotNull(message = "是否全局资源不能为空")
    private Boolean global;
    private String sourceName;
    @ColumnIgnore
    private List<String> allSource;
    private Boolean includeSub;
    @TreeChildrenList
    @ColumnIgnore
    private List<SysResDTO> children;
    private Boolean enable;

    public SysResEntity toEntity() {
        return BeanUtils.copyProperties(this, SysResEntity.class, true);
    }
}
