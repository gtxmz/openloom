package com.openloom.core.controller.file;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.domain.file.FileQuery;
import com.openloom.core.service.file.IFileService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.core.handle.Context;

@Controller
@Mapping("/file")
public class FileController {
    @Inject
    private IFileService fileService;

    @Mapping("/get")
    @AuthPerm(Perms.FILE_DOWNLOAD)
    public void get(Long id, Context context, Boolean attachment) {
        fileService.readToResponse(id, context, attachment);
    }

    @Mapping("/list")
    @AuthPerm(Perms.FILE_LIST)
    public ApiResult list(FileQuery query) {
        return ApiResult.ok(fileService.getFilePageList(query));
    }

    @Mapping("/delete")
    @SuperAdmin//通用文件删除接口，需要超管权限，具体业务维度的文件删除在对应业务侧处理
    @Log(module = "通用文件删除接口", businessType = BusinessType.DELETE)
    public void delete(Long fileId) {
        fileService.delete(fileId);
    }
}
