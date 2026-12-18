package com.openloom.core.domain.menu;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import com.openloom.common.domain.ITreeEntity;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

@Data
@FieldNameConstants
public class SysSimpleMenuDTO implements ITreeEntity {
    @TreeId
    private Long id;
    /**
     * 平台（PC/MOBILE）
     */
    @NotNull(message = "平台不能为空")
    private MenuPlatform platform;
    /**
     * 菜单标题
     */
    @NotBlank(message = "菜单名称不能为空")
    @Length(max = 255, message = "菜单名称长度不能超过255个字符")
    private String title;
    /**
     * 是否启用
     */
    private Boolean enable;
    /**
     * 名称
     */
    @Length(max = 255, message = "名称长度不能超过255个字符")
    private String name;
    /**
     * 上级ID
     */
    @TreeParentId
    private Long parentId;
    @ColumnIgnore
    @TreeChildrenList
    private List<SysSimpleMenuDTO> children;
    /**
     * 排序
     */
    @NotNull(message = "排序不能为空")
    private Integer sort;
    /**
     * 祖级列表
     */
    @Length(max = 210, message = "祖级列表长度不能超过210个字符")
    private String ancestors;
}
