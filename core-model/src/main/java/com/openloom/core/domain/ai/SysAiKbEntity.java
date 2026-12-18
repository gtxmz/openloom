package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.ai.proxy.SysAiKbEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * AI知识库
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_kb", comment = "AI知识库")
@TableIndex(name = "idx_ai_kb_name", fields = {"name"}, comment = "按名称检索知识库")
@TableIndex(name = "idx_ai_kb_comp", fields = {"compId"}, comment = "按公司/租户检索知识库")
@EasyAlias("aiKb")
@EntityFileProxy
public class SysAiKbEntity extends CompEntity implements ProxyEntityAvailable<SysAiKbEntity, SysAiKbEntityProxy> {
    /**
     * 知识库名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "知识库名称")
    private String name;
    /**
     * 知识库描述
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "知识库描述")
    private String description;
    /**
     * 向量化模型id（EMBEDDING类型模型）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "向量化模型id（EMBEDDING类型模型）")
    private Long embeddingModelId;
    /**
     * 分块大小（字符数）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "分块大小（字符数）")
    private Integer chunkSize;
    /**
     * 分块重叠字符数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "分块重叠字符数")
    private Integer chunkOverlap;
    /**
     * 向量维度（取自向量化模型配置，用于索引快照校验）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "向量维度（取自向量化模型配置，用于索引快照校验）")
    private Integer dim;
    /**
     * 向量数据版本号（块增删时+1，驱动索引快照重建）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "向量数据版本号（块增删时+1，驱动索引快照重建）")
    private Integer vectorRev;
    /**
     * 当前索引快照的文件id（经文件服务托管）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "当前索引快照的文件id（经文件服务托管）")
    private Long indexFileId;
    /**
     * 索引指纹（向量化模型id+维度+相似度+版本号+构建参数），用于判断快照是否与数据一致
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "索引指纹（向量化模型id+维度+相似度+版本号+构建参数），用于判断快照是否与数据一致")
    private String indexFingerprint;
    /**
     * 索引快照发布时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "索引快照发布时间")
    private LocalDateTime indexUpdatedTime;

    /**
     * 转换为DTO
     *
     * @return 知识库DTO
     */
    public SysAiKbDTO toDTO() {
        return BeanUtils.copyProperties(this, SysAiKbDTO.class);
    }
}
