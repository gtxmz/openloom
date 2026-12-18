package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.ai.proxy.SysAiKbDocEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 知识库文档（上传后自动后台编码）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_kb_doc", comment = "知识库文档（上传后自动后台编码）")
@TableIndex(name = "idx_ai_kb_doc_kb", fields = {"kbId"}, comment = "按知识库检索文档")
@TableIndex(name = "idx_ai_kb_doc_comp", fields = {"compId"}, comment = "按公司/租户检索文档")
@EasyAlias("aiKbDoc")
@EntityFileProxy
public class SysAiKbDocEntity extends CompEntity implements ProxyEntityAvailable<SysAiKbDocEntity, SysAiKbDocEntityProxy> {
    /**
     * 所属知识库id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属知识库id")
    private Long kbId;
    /**
     * 文档文件id（经文件服务托管）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "文档文件id（经文件服务托管）")
    private Long fileId;
    /**
     * 原始文件名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "原始文件名")
    private String fileName;
    /**
     * 扩展名（小写，不含点，如 txt/md/html/docx/pdf）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "扩展名（小写，不含点，如 txt/md/html/docx/pdf）")
    private String ext;
    /**
     * 文件大小（字节）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "文件大小（字节）")
    private Long size;
    /**
     * 编码状态（PENDING=待编码，ENCODING=编码中，READY=完成，FAILED=失败）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "编码状态（PENDING=待编码，ENCODING=编码中，READY=完成，FAILED=失败）")
    private AiDocStatusEnum status;
    /**
     * 分块数量（编码完成后回填）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "分块数量（编码完成后回填）")
    private Integer chunkCount;
    /**
     * 抽取图片数量（编码完成后回填）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "抽取图片数量（编码完成后回填）")
    private Integer imageCount;
    /**
     * 失败原因（status=FAILED时）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "失败原因（status=FAILED时）")
    private String errorMsg;

    /**
     * 转换为DTO
     *
     * @return 文档DTO
     */
    public SysAiKbDocDTO toDTO() {
        return BeanUtils.copyProperties(this, SysAiKbDocDTO.class);
    }
}
