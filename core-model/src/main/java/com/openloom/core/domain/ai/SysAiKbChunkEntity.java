package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.ai.proxy.SysAiKbChunkEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 知识块（文档分块及其向量）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_kb_chunk", comment = "知识块（文档分块及其向量）")
@TableIndex(name = "idx_ai_kb_chunk_kb_doc", fields = {"kbId", "docId", "seq"}, comment = "按知识库+文档+序号读取知识块（索引构建与检索的主路径）")
@EasyAlias("aiKbChunk")
@EntityFileProxy
public class SysAiKbChunkEntity extends CompEntity implements ProxyEntityAvailable<SysAiKbChunkEntity, SysAiKbChunkEntityProxy> {
    /**
     * 所属知识库id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属知识库id")
    private Long kbId;
    /**
     * 所属文档id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属文档id")
    private Long docId;
    /**
     * 块序号（文档内从0开始，与索引快照的节点序号一一对应）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "块序号（文档内从0开始，与索引快照的节点序号一一对应）")
    private Integer seq;
    /**
     * 块文本内容
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "块文本内容")
    private String content;
    /**
     * 向量（float32小端字节的base64编码）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "向量（float32小端字节的base64编码）")
    private String vector;
    /**
     * 估算token数（字符数/4取整，仅展示参考）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "估算token数（字符数/4取整，仅展示参考）")
    private Integer tokenCount;
}
