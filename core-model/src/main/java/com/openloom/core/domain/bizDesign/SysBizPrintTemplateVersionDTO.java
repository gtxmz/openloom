package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;

/**
 * 打印模板版本DTO
 * <p>{@link SysBizPrintTemplateVersionEntity}</p>
 *
 */
@Data
public class SysBizPrintTemplateVersionDTO {
    /**
     * 主键ID
     */
    private Long id;
    /**
     * 所属打印模板ID
     */
    @NotNull(message = "打印模板ID不能为空")
    private Long templateId;
    /**
     * 版本号
     */
    @NotNull(message = "版本号不能为空")
    private Integer version;
    /**
     * 该版本模板内容快照
     */
    private String template;
    /**
     * 版本说明
     */
    @Length(max = 500, message = "版本说明长度不能超过500个字符")
    private String description;
    /**
     * 创建人ID（版本行发布人）
     */
    private Long createBy;
    /**
     * 发布人姓名（查询时回填）
     */
    @ColumnIgnore
    private String createByName;
    /**
     * 创建时间（版本发布时间）
     */
    private LocalDateTime createTime;

    /**
     * 转换为实体
     *
     * @return 打印模板版本实体
     */
    public SysBizPrintTemplateVersionEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizPrintTemplateVersionEntity.class);
    }
}
