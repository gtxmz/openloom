package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 打印模板DTO
 * <p>{@link SysBizPrintTemplateEntity}</p>
 *
 */
@Data
public class SysBizPrintTemplateDTO {
    /**
     * 主键ID
     */
    private Long id;
    /**
     * 所属业务ID（可空，独立创建时为null）
     */
    private Long businessId;
    /**
     * 模板名称
     */
    @NotBlank(message = "模板名称不能为空")
    @Length(max = 100, message = "模板名称长度不能超过100个字符")
    private String name;
    /**
     * 模板编码
     */
    @NotBlank(message = "模板编码不能为空")
    @Length(max = 50, message = "模板编码长度不能超过50个字符")
    private String code;
    /**
     * 关联的主表数据模型ID（可空）
     */
    private Long modelId;
    /**
     * 模板内容（Univer Workbook JSON）
     */
    private String template;
    /**
     * 纸张尺寸（A4/A5/B5/自定义）
     */
    @Length(max = 20, message = "纸张尺寸长度不能超过20个字符")
    private String paperSize;
    /**
     * 纸张方向（portrait/landscape）
     */
    @Length(max = 10, message = "纸张方向长度不能超过10个字符")
    private String orientation;
    /**
     * 页边距配置JSON
     */
    @Length(max = 200, message = "页边距配置长度不能超过200个字符")
    private String margins;
    /**
     * 描述
     */
    @Length(max = 500, message = "描述长度不能超过500个字符")
    private String description;
    /**
     * 是否启用
     */
    @NotNull(message = "是否启用不能为空")
    private Boolean enable;
    /**
     * 当前生效版本号
     */
    private Integer version;
    /**
     * 历史最大版本号
     */
    private Integer maxVersion;
    /**
     * 最新版本号（展示口径）
     */
    @ColumnIgnore
    private Integer latestVersion;
    /**
     * 版本说明（仅保存为新版本时使用）
     */
    @ColumnIgnore
    private String versionDescription;

    /**
     * 转换为实体
     *
     * @return 打印模板实体
     */
    public SysBizPrintTemplateEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizPrintTemplateEntity.class);
    }
}
