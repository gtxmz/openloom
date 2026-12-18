package com.openloom.core.domain.bizDesign;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;

/**
 * {@link SysBizViewVersionEntity}
 */
@Data
public class SysBizViewVersionDTO {
    protected Long id;
    @NotNull(message = "所属视图ID不能为空")
    private Long viewId;
    @NotNull(message = "版本号不能为空")
    private Integer version;
    private String schema;
    private String overrides;
    private String description;
    private Long createBy;
    /**
     * 发布人姓名（查询时回填）
     */
    private String createByName;
    private LocalDateTime createTime;

    public SysBizViewVersionEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizViewVersionEntity.class);
    }
}
