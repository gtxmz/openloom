package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * {@link SysBizViewEntity}
 */
@Data
public class SysBizViewDTO {
    protected Long id;
    @NotNull(message = "所属业务ID不能为空")
    private Long businessId;
    @NotBlank(message = "视图名称不能为空")
    @Length(max = 50, message = "视图名称长度不能超过50个字符")
    private String name;
    @NotBlank(message = "视图编码不能为空")
    @Length(max = 50, message = "视图编码长度不能超过50个字符")
    private String code;
    @NotBlank(message = "视图类型不能为空")
    @Length(max = 20, message = "视图类型长度不能超过20个字符")
    private String type;
    private Long baseViewId;
    private String schema;
    private String overrides;
    @Length(max = 500, message = "描述长度不能超过500个字符")
    private String description;
    @NotNull(message = "是否启用不能为空")
    private Boolean enable;
    /**
     * 当前生效版本号
     */
    private Integer version;
    /**
     * 最新版本号（展示口径：max(当前生效版本, 版本表现存最大版本)）
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private Integer latestVersion;
    /**
     * 版本说明（仅保存为新版本时使用，写入版本行）
     */
    @ColumnIgnore//该字段在数据库中不存在，避免select该类的时候报错
    private String versionDescription;

    public SysBizViewEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizViewEntity.class);
    }
}
