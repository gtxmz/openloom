package com.openloom.core.controller.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.ai.AiKbDocQuery;
import com.openloom.core.domain.ai.SysAiChatReferenceImage;
import com.openloom.core.domain.ai.SysAiKbDocDTO;
import com.openloom.core.service.ai.IAiKbDocService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.io.IOException;
import java.util.List;

/**
 * AI知识库文档
 */
@Controller
@Mapping("/aiKbDoc")
@Valid
@XSlf4j
@Post
public class AiKbDocController {
    @Inject
    private IAiKbDocService aiKbDocService;

    /**
     * 分页查询文档列表
     *
     * @param query 查询条件
     * @return 文档分页列表
     */
    @Mapping("/list")
    @AuthPerm(Perms.AI_KB_DOC_LIST)
    public EasyPageResult<SysAiKbDocDTO> list(AiKbDocQuery query) {
        return aiKbDocService.getPageList(query);
    }

    /**
     * 上传文档（保存文件并创建文档记录，事务提交后自动触发后台编码）
     *
     * @param kbId  知识库id
     * @param files 上传的文件列表
     * @throws IOException 文件读取失败时抛出
     */
    @Mapping("/upload")
    @SuperAdmin
    @Log(businessType = BusinessType.BATCH_IMPORT, module = "知识库文档")
    public void upload(@NotNull(message = "知识库ID不能为空") Long kbId, UploadedFile[] files) throws IOException {
        aiKbDocService.upload(kbId, files);
    }

    /**
     * 重新编码文档（重新解析、分块、向量化）
     *
     * @param docId 文档id
     */
    @Mapping("/reencode")
    @SuperAdmin
    @Log(businessType = BusinessType.UPDATE, module = "知识库文档")
    public void reencode(@NotNull(message = "文档ID不能为空") Long docId) {
        aiKbDocService.reencode(docId);
    }

    /**
     * 删除文档（含编码数据）
     *
     * @param docIds 文档id列表
     */
    @Mapping("/delete")
    @SuperAdmin
    @Log(businessType = BusinessType.DELETE, module = "知识库文档")
    public void delete(@NotNull(message = "参数不能为null") @Validated List<Long> docIds) {
        aiKbDocService.delete(docIds);
    }

    /**
     * 获取文档抽取的图片列表（管理端预览，按知识块顺序排列）
     *
     * @param docId 文档id
     * @return 图片列表
     */
    @Mapping("/images")
    @AuthPerm(Perms.AI_KB_DOC_LIST)
    public List<SysAiChatReferenceImage> images(@NotNull(message = "文档ID不能为空") Long docId) {
        return aiKbDocService.listImages(docId);
    }

    /**
     * 文档图片流（管理端预览，下载类接口用GET）
     *
     * @param imageId 图片文件id
     */
    @Get
    @Mapping("/image")
    @AuthPerm(Perms.AI_KB_DOC_LIST)
    public void image(@NotNull(message = "图片ID不能为空") Long imageId) {
        aiKbDocService.writeImage(imageId);
    }
}
