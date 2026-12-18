package com.openloom.core.service.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.ai.AiKbDocQuery;
import com.openloom.core.domain.ai.SysAiChatReferenceImage;
import com.openloom.core.domain.ai.SysAiKbDocDTO;
import org.jspecify.annotations.NonNull;
import org.noear.solon.core.handle.UploadedFile;

import java.io.IOException;
import java.util.List;

/**
 * AI知识库文档服务
 */
public interface IAiKbDocService {
    /**
     * 上传文档（保存文件并创建文档记录，事务提交后自动触发后台编码）
     *
     * @param kbId  知识库id
     * @param files 上传的文件列表
     * @throws IOException 文件读取失败时抛出
     */
    void upload(Long kbId, UploadedFile[] files) throws IOException;

    /**
     * 获取文档分页列表
     *
     * @param query 查询条件
     * @return 文档分页列表
     */
    @NonNull
    EasyPageResult<SysAiKbDocDTO> getPageList(AiKbDocQuery query);

    /**
     * 重新编码文档（重新解析、分块、向量化）
     *
     * @param docId 文档id
     */
    void reencode(Long docId);

    /**
     * 删除文档（含编码数据）
     *
     * @param docIds 文档id列表
     */
    void delete(List<Long> docIds);

    /**
     * 删除知识库下的全部文档（含编码数据）
     *
     * @param kbId 知识库id
     */
    void deleteByKb(Long kbId);

    /**
     * 获取文档抽取的图片列表（管理端预览，按知识块顺序排列）
     *
     * @param docId 文档id
     * @return 图片列表
     */
    @NonNull
    List<SysAiChatReferenceImage> listImages(Long docId);

    /**
     * 将内嵌图片以流式写入响应（外链图片不允许，请直接访问原始地址）
     *
     * @param imageId 图片文件id
     */
    void writeImage(Long imageId);
}
