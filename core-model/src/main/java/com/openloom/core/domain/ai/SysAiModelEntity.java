package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.Encryption;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.ai.proxy.SysAiModelEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * AI模型配置（对话模型与向量化模型）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_model", comment = "AI模型配置（对话模型与向量化模型）")
@TableIndex(name = "idx_ai_model_name", fields = {"name"}, comment = "按名称检索AI模型")
@TableIndex(name = "idx_ai_model_comp", fields = {"compId"}, comment = "按公司/租户检索AI模型")
@EasyAlias("aiModel")
@EntityFileProxy
public class SysAiModelEntity extends CompEntity implements ProxyEntityAvailable<SysAiModelEntity, SysAiModelEntityProxy> {
    /**
     * 模型名称（展示用）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "模型名称（展示用）")
    private String name;
    /**
     * 模型类型（DIALOG=对话模型，EMBEDDING=向量化模型）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "模型类型（DIALOG=对话模型，EMBEDDING=向量化模型）")
    private AiModelTypeEnum type;
    /**
     * 接口基础地址（OpenAI兼容协议，如 https://api.openai.com/v1）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "接口基础地址（OpenAI兼容协议，如 https://api.openai.com/v1）")
    private String baseUrl;
    /**
     * 调用密钥（加密存储）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "调用密钥（加密存储）")
    private String apiKey;
    /**
     * 模型标识（如 gpt-4o、text-embedding-3-small）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "模型标识（如 gpt-4o、text-embedding-3-small）")
    private String modelName;
    /**
     * 对话接口路径（默认 /chat/completions）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "对话接口路径（默认 /chat/completions）")
    private String chatPath;
    /**
     * 向量化接口路径（默认 /embeddings）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "向量化接口路径（默认 /embeddings）")
    private String embeddingPath;
    /**
     * 向量维度（EMBEDDING模型必须配置）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "向量维度（EMBEDDING模型必须配置）")
    private Integer dim;
    /**
     * 采样温度（默认0.7）
     */
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 5, scale = 4, comment = "采样温度（默认0.7）")
    private BigDecimal temperature;
    /**
     * 核采样（默认1）
     */
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 5, scale = 4, comment = "核采样（默认1）")
    private BigDecimal topP;
    /**
     * 单次生成最大token数（可空，由上游默认）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "单次生成最大token数（可空，由上游默认）")
    private Integer maxTokens;
    /**
     * 上下文窗口大小（token，可空；为空时按不支持长上下文任务处理）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "上下文窗口大小（token，可空）")
    private Integer contextWindow;
    /**
     * 是否支持工具调用（可空，为空按不支持处理）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否支持工具调用（可空，为空按不支持处理）")
    private Boolean supportTools;
    /**
     * 是否支持流式输出（可空，为空按不支持处理）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否支持流式输出（可空，为空按不支持处理）")
    private Boolean supportStream;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enabled;
    /**
     * 关联的接口客户端id（可空，用于代理、超时等配置的复用）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "关联的接口客户端id（可空，用于代理、超时等配置的复用）")
    private Long clientId;

    /**
     * 转换为DTO
     *
     * @return 模型DTO
     */
    public SysAiModelDTO toDTO() {
        return BeanUtils.copyProperties(this, SysAiModelDTO.class);
    }
}
