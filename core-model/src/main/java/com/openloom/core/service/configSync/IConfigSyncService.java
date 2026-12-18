package com.openloom.core.service.configSync;

import com.openloom.core.domain.configSync.SyncApplyResult;
import com.openloom.core.domain.configSync.SyncCandidatesQuery;
import com.openloom.core.domain.configSync.SyncCandidatesResult;
import com.openloom.core.domain.configSync.SyncCandidateDiffQuery;
import com.openloom.core.domain.configSync.SyncCandidateDiffResult;
import com.openloom.core.domain.configSync.SyncExportQuery;
import com.openloom.core.domain.configSync.SyncExportResult;
import com.openloom.core.domain.configSync.SyncPreviewResult;
import com.openloom.core.domain.configSync.SyncRemoteRequest;
import com.openloom.core.domain.configSync.SyncSourceDTO;
import org.noear.solon.core.handle.Context;

import java.util.List;

/**
 * 配置同步发起端服务（测试区侧）：维护目标环境、计算候选清单、携凭据调正式区预检与执行。
 * <p>
 * 凭据只在单次请求的内存中使用，认证后即丢弃，不落库、不写日志；正式区只接受本通道写入配置。
 */
public interface IConfigSyncService {

    /**
     * 目标环境列表
     *
     * @return 环境列表
     */
    List<SyncSourceDTO> listSources();

    /**
     * 新增或更新目标环境（地址需通过传输安全校验）
     *
     * @param dto 环境配置
     */
    void saveSource(SyncSourceDTO dto);

    /**
     * 删除目标环境
     *
     * @param id 环境主键
     */
    void deleteSource(Long id);

    /**
     * 计算候选清单：勾选入口对象后自动带出依赖闭包
     *
     * @param query 勾选的入口对象（为空表示全部对象）
     * @return 候选清单
     */
    SyncCandidatesResult candidates(SyncCandidatesQuery query);

    /**
     * 候选清单差异比对：认证正式区后，用源侧全量摘要与目标侧现状逐项比对，仅返回有差异的项。
     * <p>
     * 每次打开候选清单都需要重新输入正式区超管凭据；凭据只在本次请求内存中使用，不落库、不写日志。
     *
     * @param query 目标环境 + 正式区超管凭据
     * @return 差异结果（逐项状态 + 目标多出对象）
     */
    SyncCandidateDiffResult candidateDiff(SyncCandidateDiffQuery query);

    /**
     * 预检：组装同步包并调用正式区 dry-run 校验
     *
     * @param request 目标环境 + 凭据 + 勾选对象
     * @return 逐行预检结论
     */
    SyncPreviewResult preview(SyncRemoteRequest request);

    /**
     * 执行：组装同步包并调用正式区整包落库
     *
     * @param request 目标环境 + 凭据 + 勾选对象
     * @return 执行结果
     */
    SyncApplyResult execute(SyncRemoteRequest request);

    /**
     * 导出离线包：与在线同步使用同一包结构，落盘为 JSON 文件
     *
     * @param query 勾选的入口对象（为空表示全部导出）
     * @return 托管文件 ID 与文件名
     */
    SyncExportResult exportPackage(SyncExportQuery query);

    /**
     * 下载离线包：仅放行本功能生成的文件，避免托管文件被越权读取
     *
     * @param fileId 文件 ID
     * @param ctx    当前请求上下文
     */
    void downloadExport(Long fileId, Context ctx);
}
