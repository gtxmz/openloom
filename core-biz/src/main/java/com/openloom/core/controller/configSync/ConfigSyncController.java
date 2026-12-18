package com.openloom.core.controller.configSync;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.constant.HttpStatus;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.annotation.RateLimit;
import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.domain.configSync.SyncApplyResult;
import com.openloom.core.domain.configSync.SyncAuthDTO;
import com.openloom.core.domain.configSync.SyncBootstrapDTO;
import com.openloom.core.domain.configSync.SyncCandidateDiffQuery;
import com.openloom.core.domain.configSync.SyncCandidatesQuery;
import com.openloom.core.domain.configSync.SyncExportQuery;
import com.openloom.core.domain.configSync.SyncImportDTO;
import com.openloom.core.domain.configSync.SyncInventoryQuery;
import com.openloom.core.domain.configSync.SyncLogDetailDTO;
import com.openloom.core.domain.configSync.SyncLogListDTO;
import com.openloom.core.domain.configSync.SyncLogQuery;
import com.openloom.core.domain.configSync.SyncOperator;
import com.openloom.core.domain.configSync.SyncPackage;
import com.openloom.core.domain.configSync.SyncPackageCodec;
import com.openloom.core.domain.configSync.SyncRemoteRequest;
import com.openloom.core.domain.configSync.SyncSourceDTO;
import com.openloom.core.domain.security.RateLimitDim;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.service.configSync.IConfigSyncLogService;
import com.openloom.core.service.configSync.IConfigSyncService;
import com.openloom.core.service.configSync.IConfigSyncTargetService;
import com.openloom.core.service.impl.configSync.ConfigSyncRemoteClient;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.io.IOException;

/**
 * 配置同步：测试区侧的发起入口 + 正式区侧的接收入口。
 * <p>
 * 两套接口同进程共存，用路径区分角色：{@code /configSync/*} 为发起端（仅超管可访问，不设权限码），
 * {@code /configSync/receive/*} 为接收端（免登录，凭超管口令 + 动态码换同步令牌）。
 * <p>
 * 凭据安全：接收端与发起端中携带密码/动态码的接口关闭访问日志（{@link AccessLogIgnore}），
 * 请求体中的密码与动态码不进入任何持久化日志；接收端的包体接口（预检/执行/现状摘要）保留访问日志，
 * 以满足「谁在何时对正式区发起同步」的可追溯要求。接收端接口一律限流，避免被当作口令爆破通道。
 */
@Controller
@Mapping("/configSync")
@Post
@Valid
@XSlf4j
public class ConfigSyncController {
    @Inject
    private IConfigSyncService configSyncService;
    @Inject
    private IConfigSyncTargetService configSyncTargetService;
    @Inject
    private IConfigSyncLogService configSyncLogService;

    /**
     * 导出离线包：与在线同步同一包结构，落盘为 JSON 文件
     *
     * @param query 勾选的入口对象
     * @return 托管文件 ID 与文件名
     */
    @Mapping("/export")
    @SuperAdmin
    @Log(module = "配置同步", businessType = BusinessType.SELECT)
    public ApiResult export(SyncExportQuery query) {
        var started = System.currentTimeMillis();
        try {
            var result = configSyncService.exportPackage(query);
            configSyncLogService.recordExport(result, started, null);
            return ApiResult.ok(result);
        } catch (RuntimeException e) {
            configSyncLogService.recordExport(null, started, e);
            throw e;
        }
    }

    /**
     * 下载离线包（GET 新窗口直下，不经 axios 内存）
     *
     * @param fileId 文件 ID
     * @param ctx    请求上下文
     */
    @Mapping("/export/download")
    @Get
    @SuperAdmin
    public void downloadExport(@NotNull(message = "文件ID不能为空") Long fileId, Context ctx) {
        configSyncService.downloadExport(fileId, ctx);
    }

    /**
     * 目标环境列表（测试区维护的正式区地址）
     *
     * @return 环境列表
     */
    @Mapping("/sources")
    @SuperAdmin
    public ApiResult sources() {
        return ApiResult.ok(configSyncService.listSources());
    }

    /**
     * 新增或更新目标环境
     *
     * @param dto 环境配置
     * @return 操作结果
     */
    @Mapping("/source/save")
    @SuperAdmin
    @Log(module = "配置同步", businessType = BusinessType.UPDATE)
    public ApiResult saveSource(SyncSourceDTO dto) {
        configSyncService.saveSource(dto);
        return ApiResult.ok();
    }

    /**
     * 删除目标环境
     *
     * @param id 环境主键
     * @return 操作结果
     */
    @Mapping("/source/delete")
    @SuperAdmin
    @Log(module = "配置同步", businessType = BusinessType.DELETE)
    public ApiResult deleteSource(@NotNull(message = "环境ID不能为空") Long id) {
        configSyncService.deleteSource(id);
        return ApiResult.ok();
    }

    /**
     * 候选清单：勾选入口对象后自动带出依赖闭包
     *
     * @param query 勾选的入口对象
     * @return 候选清单
     */
    @Mapping("/candidates")
    @SuperAdmin
    public ApiResult candidates(SyncCandidatesQuery query) {
        return ApiResult.ok(configSyncService.candidates(query));
    }

    /**
     * 候选清单差异比对：认证正式区后逐项比对内容摘要，仅返回有差异的项
     *
     * @param query 目标环境 + 正式区超管凭据
     * @return 差异结果
     */
    @Mapping("/candidates/diff")
    @SuperAdmin
    @AccessLogIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult candidateDiff(SyncCandidateDiffQuery query) {
        return ApiResult.ok(configSyncService.candidateDiff(query));
    }

    /**
     * 预检：携正式区超管凭据，调正式区做 dry-run 校验
     *
     * @param request 目标环境 + 凭据 + 勾选对象
     * @return 逐行预检结论
     */
    @Mapping("/preview")
    @SuperAdmin
    @AccessLogIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult preview(SyncRemoteRequest request) {
        return ApiResult.ok(configSyncService.preview(request));
    }

    /**
     * 执行：携正式区超管凭据，调正式区整包落库
     *
     * @param request 目标环境 + 凭据 + 勾选对象
     * @return 执行结果
     */
    @Mapping("/execute")
    @SuperAdmin
    @AccessLogIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult execute(SyncRemoteRequest request) {
        var started = System.currentTimeMillis();
        try {
            var result = configSyncService.execute(request);
            configSyncLogService.recordExecute(request.getSourceId(), result, started, null);
            return ApiResult.ok(result);
        } catch (RuntimeException e) {
            configSyncLogService.recordExecute(request.getSourceId(), null, started, e);
            throw e;
        }
    }

    /**
     * 当前部署的同步角色状态：是否冻结（正式区）、清零确认文案
     *
     * @return 角色状态
     */
    @Mapping("/status")
    @SuperAdmin
    public ApiResult status() {
        return ApiResult.ok(configSyncTargetService.status());
    }

    /**
     * 同步记录分页：测试区与正式区各自只看本库记录（列表不含明细长文本）
     *
     * @param query 分页与筛选条件
     * @return 记录分页结果
     */
    @Mapping("/log/page")
    @SuperAdmin
    public EasyPageResult<SyncLogListDTO> logPage(SyncLogQuery query) {
        return configSyncLogService.page(query);
    }

    /**
     * 同步记录详情：返回明细与提示项 JSON，前端按动作类型分支渲染
     *
     * @param id 记录主键
     * @return 记录详情
     */
    @Mapping("/log/detail")
    @SuperAdmin
    public SyncLogDetailDTO logDetail(@NotNull(message = "记录ID不能为空") Long id) {
        return configSyncLogService.detail(id);
    }

    /**
     * 初始化清零：清空本部署的全部业务配置表（仅冻结的正式区可用，之后由测试区全量同步接管）
     *
     * @param dto 动态码与输入型确认文案
     * @return 逐表清零结果
     */
    @Mapping("/bootstrap")
    @SuperAdmin
    @AccessLogIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult bootstrap(SyncBootstrapDTO dto) {
        var started = System.currentTimeMillis();
        try {
            var result = configSyncTargetService.bootstrap(dto);
            configSyncLogService.recordBootstrap(result, started, null);
            return ApiResult.ok(result);
        } catch (RuntimeException e) {
            configSyncLogService.recordBootstrap(null, started, e);
            throw e;
        }
    }

    /**
     * 离线包上传：把浏览器选择的同步包文件托管到文件服务，返回文件 ID
     *
     * @param file 同步包文件
     * @return 托管文件 ID
     * @throws IOException 读取上传内容失败
     */
    @Mapping("/import/upload")
    @SuperAdmin
    @AccessLogIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult importUpload(UploadedFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(HttpStatus.ERROR, "同步包文件不能为空");
        }
        return ApiResult.ok(configSyncTargetService.uploadImportPackage(file.getContentAsBytes()));
    }

    /**
     * 离线包预检：读入上传的包文件做 dry-run 校验，不落库
     *
     * @param dto 包文件 ID
     * @return 逐行预检结论
     */
    @Mapping("/import/preview")
    @SuperAdmin
    @AccessLogIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult importPreview(SyncImportDTO dto) {
        return ApiResult.ok(configSyncTargetService.importPreview(dto));
    }

    /**
     * 离线包执行：整包落库，需当前超管动态码二次确认
     *
     * @param dto 包文件 ID 与动态码
     * @return 执行结果
     */
    @Mapping("/import/apply")
    @SuperAdmin
    @AccessLogIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult importApply(SyncImportDTO dto) {
        var started = System.currentTimeMillis();
        var fileId = dto == null ? null : dto.getFileId();
        try {
            var result = configSyncTargetService.importApply(dto);
            configSyncLogService.recordImport(fileId, result, started, null);
            return ApiResult.ok(result);
        } catch (RuntimeException e) {
            configSyncLogService.recordImport(fileId, null, started, e);
            throw e;
        }
    }

    /**
     * 接收端：凭据认证并签发短时同步令牌
     *
     * @param ctx 请求上下文（凭据为 gzip 压缩的 JSON 请求体）
     * @return 同步令牌
     */
    @Mapping("/receive/auth")
    @AuthIgnore
    @AccessLogIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult receiveAuth(Context ctx) {
        return ApiResult.ok(configSyncTargetService.auth(readPayload(ctx, SyncAuthDTO.class)));
    }

    /**
     * 接收端：整包预检（dry-run，不落库）
     *
     * @param ctx 请求上下文（同步包为 gzip 压缩的 JSON 请求体）
     * @return 逐行预检结论
     */
    @Mapping("/receive/preview")
    @AuthIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult receivePreview(Context ctx) {
        issueRotatedToken(ctx);
        return ApiResult.ok(configSyncTargetService.preview(readPackage(ctx)));
    }

    /**
     * 接收端：整包执行（按对象类型分块、每 500 行一批提交，主键幂等 upsert 可续传）
     *
     * @param ctx 请求上下文（同步包为 gzip 压缩的 JSON 请求体）
     * @return 执行结果
     */
    @Mapping("/receive/apply")
    @AuthIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult receiveApply(Context ctx) {
        var started = System.currentTimeMillis();
        String account = null;
        SyncPackage pkg = null;
        try {
            var operator = configSyncTargetService.checkToken(token(ctx));
            account = operator.getAccount();
            writeRotatedToken(ctx, operator);
            var received = readPackage(ctx);
            pkg = received;
            //接收端无登录上下文：以认证超管身份落库，审计列由拦截器按该身份强制填充
            var result = AuthSupport.runAs(operator.getAdminId(), () -> configSyncTargetService.apply(received));
            configSyncLogService.recordReceive(account, pkg, result, started, null);
            return ApiResult.ok(result);
        } catch (RuntimeException e) {
            //令牌失效、读包失败也留痕：否则正式区事后无法解释「为什么这次同步没生效」
            configSyncLogService.recordReceive(account, pkg, null, started, e);
            throw e;
        }
    }

    /**
     * 接收端：目标侧现状摘要（只读，不落库）
     *
     * @param ctx 请求上下文（源侧全量对象清单为 gzip 压缩的 JSON 请求体）
     * @return 目标侧摘要
     */
    @Mapping("/receive/inventory")
    @AuthIgnore
    @RateLimit(scene = RateLimitScene.CONFIG_SYNC, dims = {RateLimitDim.IP})
    public ApiResult receiveInventory(Context ctx) {
        issueRotatedToken(ctx);
        return ApiResult.ok(configSyncTargetService.inventory(readPayload(ctx, SyncInventoryQuery.class)));
    }

    /**
     * 校验同步令牌并把轮换出的新令牌写回响应头（一次性令牌：旧令牌校验通过即失效）
     *
     * @param ctx 请求上下文
     */
    private void issueRotatedToken(Context ctx) {
        writeRotatedToken(ctx, configSyncTargetService.checkToken(token(ctx)));
    }

    /**
     * 把轮换出的新令牌写回响应头，供源侧下一次调用使用
     *
     * @param ctx      请求上下文
     * @param operator 令牌操作者（含轮换后的新令牌）
     */
    private void writeRotatedToken(Context ctx, SyncOperator operator) {
        if (operator != null && StringUtils.isNotEmpty(operator.getToken())) {
            ctx.headerSet(ConfigSyncRemoteClient.TOKEN_HEADER, operator.getToken());
        }
    }

    /**
     * 读取同步令牌请求头
     *
     * @param ctx 请求上下文
     * @return 同步令牌
     */
    private String token(Context ctx) {
        return ctx.header(ConfigSyncRemoteClient.TOKEN_HEADER);
    }

    /**
     * 读取同步包：请求体按 gzip 魔数判断并解压后反序列化
     *
     * @param ctx 请求上下文
     * @return 同步包
     */
    private SyncPackage readPackage(Context ctx) {
        byte[] bytes;
        try {
            bytes = ctx.bodyAsBytes();
        } catch (IOException e) {
            throw new BusinessException(HttpStatus.ERROR, "读取同步包失败：" + e.getMessage());
        }
        return SyncPackageCodec.read(bytes);
    }

    /**
     * 读取 gzip 压缩的 JSON 请求体并反序列化（接收端的非包体接口）
     *
     * @param ctx   请求上下文
     * @param clazz 目标类型
     * @param <T>   目标类型
     * @return 反序列化结果
     */
    private <T> T readPayload(Context ctx, Class<T> clazz) {
        byte[] bytes;
        try {
            bytes = ctx.bodyAsBytes();
        } catch (IOException e) {
            throw new BusinessException(HttpStatus.ERROR, "读取请求体失败：" + e.getMessage());
        }
        return SyncPackageCodec.readPayload(bytes, clazz);
    }
}
