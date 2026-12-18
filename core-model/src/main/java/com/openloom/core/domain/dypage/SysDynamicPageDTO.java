package com.openloom.core.domain.dypage;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.annotation.TreeChildrenList;
import com.openloom.common.annotation.TreeId;
import com.openloom.common.annotation.TreeParentId;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.kernel.common.DesignerPlatform;
import lombok.Data;
import com.openloom.common.annotation.JsonField;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class SysDynamicPageDTO {
    @TreeId
    private Long id;
    @NotBlank(message = "动态页面/目录的名称不能为空")
    private String name;
    private DesignerPlatform platform;
    @NotNull(message = "是否是文件夹不能为空")
    private Boolean isDir;
    private String schema;
    @TreeParentId
    private Long parentId;
    @NotNull(message = "排序不能为空")
    private Integer sort;
    @JsonField(ignore = true)
    private String ancestors;
    private Boolean shareable; //是否启用分享
    private Boolean shareLoginRequired; //是否需要登录才能访问分享地址
    @NotNull(message = "是否启用不能为空")
    private Boolean enable;
    @TreeChildrenList
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private List<SysDynamicPageDTO> children;
    /**
     * 当前生效版本号（0=从未发布）
     */
    private Integer version;
    /**
     * 最新版本号（展示口径：max(当前生效版本, 版本表现存最大版本)）
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private Integer latestVersion;
    /**
     * 是否存在未发布草稿
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private Boolean hasDraft;
    /**
     * 未发布草稿配置（仅编辑页回填使用，运行时一律读 schema）
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private String draftSchema;
    /**
     * 草稿保存时间
     */
    private LocalDateTime draftUpdateTime;

    public SysDynamicPageEntity toEntity() {
        var entity = BeanUtils.copyProperties(this, SysDynamicPageEntity.class);
        if (shareable == null) {
            entity.setShareable(false);
        }
        if (shareLoginRequired == null) {
            entity.setShareLoginRequired(true);
        }
        return entity;
    }
}
