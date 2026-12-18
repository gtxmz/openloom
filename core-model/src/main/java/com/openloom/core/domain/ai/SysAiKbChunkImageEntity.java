package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.ai.proxy.SysAiKbChunkImageEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 知识块关联图片（随命中的知识展示到聊天界面）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_kb_chunk_image", comment = "知识块关联图片（随命中的知识展示到聊天界面）")
@TableIndex(name = "idx_ai_kb_chunk_image_chunk", fields = {"chunkId"}, comment = "按知识块读取关联图片")
@EasyAlias("aiKbChunkImage")
@EntityFileProxy
public class SysAiKbChunkImageEntity extends CompEntity implements ProxyEntityAvailable<SysAiKbChunkImageEntity, SysAiKbChunkImageEntityProxy> {
    /**
     * 所属知识块id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属知识块id")
    private Long chunkId;
    /**
     * 图片文件id（source=EMBED时指向文件服务托管的图片）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "图片文件id（source=EMBED时指向文件服务托管的图片）")
    private Long imageId;
    /**
     * 图片序号（块内从0开始）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "图片序号（块内从0开始）")
    private Integer seq;
    /**
     * 图片来源（EMBED=内嵌已托管，URL=外链）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "图片来源（EMBED=内嵌已托管，URL=外链）")
    private AiImageSourceEnum source;
    /**
     * 外链地址（source=URL时）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "外链地址（source=URL时）")
    private String url;
    /**
     * 图片名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "图片名称")
    private String name;
    /**
     * 图片扩展名（如 png/jpg，不含点）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "图片扩展名（如 png/jpg，不含点）")
    private String ext;
}
