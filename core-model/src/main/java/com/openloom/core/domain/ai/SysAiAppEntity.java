package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.ai.proxy.SysAiAppEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * AI应用（对话模型+知识库+提示词等参数的可发布组合）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_app", comment = "AI应用（对话模型+知识库+提示词等参数的可发布组合）")
@TableIndex(name = "idx_ai_app_name", fields = {"name"}, comment = "按名称检索AI应用")
@TableIndex(name = "idx_ai_app_comp", fields = {"compId"}, comment = "按公司/租户检索AI应用")
@EasyAlias("aiApp")
@EntityFileProxy
public class SysAiAppEntity extends CompEntity implements ProxyEntityAvailable<SysAiAppEntity, SysAiAppEntityProxy> {
    /**
     * 应用名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "应用名称")
    private String name;
    /**
     * 应用描述
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "应用描述")
    private String description;
    /**
     * 对话模型id（DIALOG类型模型）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "对话模型id（DIALOG类型模型）")
    private Long modelId;
    /**
     * 系统提示词
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "系统提示词")
    private String systemPrompt;
    /**
     * 检索返回条数（topK）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "检索返回条数（topK）")
    private Integer topK;
    /**
     * 相似度阈值（低于该值的命中被过滤，0~1）
     */
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 5, scale = 4, comment = "相似度阈值（低于该值的命中被过滤，0~1）")
    private BigDecimal scoreThreshold;
    /**
     * 采样温度（可空则用模型配置）
     */
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 5, scale = 4, comment = "采样温度（可空则用模型配置）")
    private BigDecimal temperature;
    /**
     * 应用状态（DRAFT=草稿，PUBLISHED=已发布）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "应用状态（DRAFT=草稿，PUBLISHED=已发布）")
    private AiAppStatusEnum status;

    /**
     * 转换为DTO
     *
     * @return 应用DTO
     */
    public SysAiAppDTO toDTO() {
        return BeanUtils.copyProperties(this, SysAiAppDTO.class);
    }
}
