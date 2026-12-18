package com.openloom.core.controller;

import com.openloom.common.annotation.Log;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.annotation.auth.IpLimit;
import com.openloom.core.domain.file.FileName;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.IFileContextService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.validation.annotation.NotNull;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.List;

/**
 * 通用公共接口
 */
@Controller
@Mapping("/common")
@XSlf4j
public class CommonController {
    /**
     * 上传文件在内存中处理的阈值：超过该值先流式落临时文件再入库
     */
    private static final long IN_MEMORY_UPLOAD_LIMIT = 1024 * 1024L;
    @Inject
    protected IFileService fileService;
    @Inject
    protected IFileContextService fileContextService;
    @Inject
    protected IBizDataDraftService bizDataDraftService;
    @Inject
    protected IConfigService configService;

    @Mapping("/prepareDraft")
    public Long prepareDraft(@NotNull(message = "业务ID不能为空") Long businessId,
                             @NotNull(message = "模型ID不能为空") Long modelId) {
        return bizDataDraftService.prepareDraft(businessId, modelId);
    }

    @Mapping("/upload")
    @Log(businessType = BusinessType.ADD, module = "文件管理")
    public Long upload(UploadedFile file) throws IOException {
        AssertUtils.isTrue(file != null && !file.isEmpty(), "文件不能为空");
        var ctx = Context.current();
        var fileContext = fileContextService.resolve(ctx);
        fileContextService.checkContextAccess(fileContext);
        var fileId = saveUploaded(file);
        fileContextService.saveContext(fileId, fileContext);
        return fileId;
    }

    /**
     * 保存上传文件：大文件先流式落临时文件再入库，避免整个请求体读入堆内存
     */
    private Long saveUploaded(UploadedFile file) throws IOException {
        var size = file.getContentSize();
        if (size > 0 && size <= IN_MEMORY_UPLOAD_LIMIT) {
            return fileService.save(file.getContentAsBytes(), file.getName(), null);
        }
        Path tmp = null;
        try (var in = file.getContent()) {
            tmp = Files.createTempFile("openloom-upload-", ".tmp");
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            return fileService.save(tmp.toFile(), file.getName(), null);
        } finally {
            if (tmp != null) {
                Files.deleteIfExists(tmp);
            }
        }
    }

    /**
     * 删除文件：只解除当前上下文与该文件的绑定。
     * <p>同一个 fileId 可能被多条业务数据、流程实例、动态页面共享（存量秒传复用），
     * 因此这里不直接删文件本体：仅当解绑后该文件已无任何上下文登记时，才删除 sys_file
     * （物理文件由清理任务按 sys_file_path 引用计数回收），避免一处删除导致其他人的附件 404。</p>
     *
     * @param id 文件ID
     */
    @Mapping("/delete")
    @Log(businessType = BusinessType.DELETE, module = "文件管理")
    public void delete(@NotNull(message = "id不能为空") Long id) {
        var ctx = Context.current();
        var fileContext = fileContextService.resolve(ctx);
        fileContextService.checkFileAccess(id, fileContext);
        //先解绑当前上下文，再按剩余引用决定是否删除文件本体
        var remaining = fileContextService.unbindContext(id, fileContext);
        if (remaining <= 0) {
            fileService.delete(id);
        }
        //删除留痕：操作人、上下文与剩余引用数（文件本体未删时便于事后追溯）
        log.warn("【文件删除】操作人={}，文件={}，上下文={}:{}，剩余上下文引用={}",
                AuthSupport.getLoginId(), id, fileContext.type(), fileContext.id(), remaining);
    }

    @Mapping("/file")
    public void file(@NotNull(message = "id不能为空") Long id,
                     Boolean attachment) {
        var ctx = Context.current();
        var fileContext = fileContextService.resolve(ctx);
        fileContextService.checkFileReadAccess(id, fileContext);
        fileService.readToResponse(id, ctx, attachment);
    }

    @Mapping("/fileName")
    public List<FileName> fileName(@NotNull(message = "id不能为空") List<Long> ids) {
        var ctx = Context.current();
        var fileContext = fileContextService.resolve(ctx);
        for (var id : ids) {
            fileContextService.checkFileReadAccess(id, fileContext);
        }
        return fileService.getNameList(ids);
    }

    /**
     * 查询文件在线预览是否可用，即预览服务地址与本系统访问地址是否均已配置。
     * 免登录可访问：仅返回开关状态、不暴露服务地址，供前端置灰判断与分享页使用
     *
     * @return true表示在线预览已启用
     */
    @Mapping("/previewConfig")
    @AuthIgnore
    @AccessLogIgnore
    public Boolean previewConfig() {
        return isPreviewEnabled();
    }

    /**
     * 签发文件的在线预览地址，与{@link #file}同口径校验文件读权限。
     * 源地址必须携带fullfilename：取流接口无扩展名，预览服务靠该参数识别文件类型；
     * 源地址经UTF-8 Base64后再做一次URL编码（双重编码），否则Base64中的+ / =会解析错乱
     *
     * @param id 文件ID
     * @return 完整的在线预览地址
     */
    @Mapping("/previewUrl")
    public String previewUrl(@NotNull(message = "id不能为空") Long id) {
        var ctx = Context.current();
        var fileContext = fileContextService.resolve(ctx);
        fileContextService.checkFileReadAccess(id, fileContext);
        AssertUtils.isTrue(isPreviewEnabled(), "文件在线预览未启用，请先配置预览服务地址与本系统访问地址");
        var fileName = fileService.getName(id);
        AssertUtils.notEmpty(fileName, "文件ID[" + id + "]不存在");
        var sourceUrl = trimTrailingSlash(configService.getString(ConfigKey.FILE_PREVIEW_SOURCE_BASE))
                + "/common/previewSource?id=" + id
                + "&fullfilename=" + URLEncoder.encode(fileName, StandardCharsets.UTF_8);
        var base64 = Base64.getEncoder().encodeToString(sourceUrl.getBytes(StandardCharsets.UTF_8));
        return trimTrailingSlash(configService.getString(ConfigKey.FILE_PREVIEW_SERVER))
                + "/onlinePreview?url=" + URLEncoder.encode(base64, StandardCharsets.UTF_8);
    }

    /**
     * 免密文件取流接口，专供在线预览服务拉取源文件。
     * 不做登录与文件上下文校验，访问控制完全依赖IP白名单，且为strict模式：
     * 白名单缺失、客户端IP不可解析、回环地址未命中白名单时一律拒绝。
     * 强制按附件输出：预览服务只消费字节流并按fullfilename识别类型，
     * 同时避免该免登录地址被浏览器当作页面渲染而执行SVG/HTML中的脚本
     *
     * @param id 文件ID
     */
    @Mapping("/previewSource")
    @AuthIgnore
    @IpLimit(value = ConfigKey.FILE_PREVIEW_IP_LIMIT, strict = true)
    public void previewSource(@NotNull(message = "id不能为空") Long id) {
        var compId = fileService.getCompIdById(id);
        AssertUtils.notNull(compId, "文件不可访问");
        //免登录请求无租户上下文，须先按文件所属租户建立上下文，否则后续查询会因租户过滤取不到数据
        AuthSupport.setCompId(compId);
        fileService.readToResponse(id, Context.current(), true);
    }

    /**
     * 判断在线预览是否已配置齐全
     *
     * @return true表示预览服务地址与本系统访问地址均非空
     */
    private boolean isPreviewEnabled() {
        var server = configService.getString(ConfigKey.FILE_PREVIEW_SERVER);
        var sourceBase = configService.getString(ConfigKey.FILE_PREVIEW_SOURCE_BASE);
        return server != null && !server.isBlank() && sourceBase != null && !sourceBase.isBlank();
    }

    /**
     * 去掉地址末尾的斜杠，避免拼接出双斜杠路径
     *
     * @param url 非空地址
     * @return 末尾无斜杠的地址
     */
    private static String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}