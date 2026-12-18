package com.openloom.core.service.configSync;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.configSync.SyncApplyResult;
import com.openloom.core.domain.configSync.SyncBootstrapResult;
import com.openloom.core.domain.configSync.SyncExportResult;
import com.openloom.core.domain.configSync.SyncLogDetailDTO;
import com.openloom.core.domain.configSync.SyncLogListDTO;
import com.openloom.core.domain.configSync.SyncLogQuery;
import com.openloom.core.domain.configSync.SyncPackage;

/**
 * 配置同步记录服务：测试区与正式区各自记录本库的同步留痕，并提供查询。
 * <p>
 * 写入点统一放在 Controller 的事务边界之外：整包落库、初始化清零、离线包应用都带事务，失败会整体回滚，
 * 记录写在事务内会跟着丢失；同时这样还能覆盖「令牌失效、认证失败而根本没执行」的场景。
 * <p>
 * 写入本身容错：内部吞掉异常只记错误日志，审计留痕不能阻断同步。
 */
public interface IConfigSyncLogService {

    /**
     * 记录导出同步包
     *
     * @param result  导出结果，error 非空时可为 null
     * @param started 开始时间（毫秒时间戳）
     * @param error   本次执行抛出的异常，成功时为 null
     */
    void recordExport(SyncExportResult result, long started, RuntimeException error);

    /**
     * 记录在线同步（测试区发起端）
     *
     * @param sourceId 目标环境主键
     * @param result   执行结果，error 非空时可为 null
     * @param started  开始时间（毫秒时间戳）
     * @param error    本次执行抛出的异常，成功时为 null
     */
    void recordExecute(Long sourceId, SyncApplyResult result, long started, RuntimeException error);

    /**
     * 记录接收同步（正式区，无登录态）
     *
     * @param account 同步令牌对应的正式区认证账号
     * @param pkg     同步包，读包失败时为 null
     * @param result  执行结果，error 非空时可为 null
     * @param started 开始时间（毫秒时间戳）
     * @param error   本次执行抛出的异常，成功时为 null
     */
    void recordReceive(String account, SyncPackage pkg, SyncApplyResult result, long started, RuntimeException error);

    /**
     * 记录离线包应用（正式区）
     *
     * @param fileId  离线包托管文件 ID
     * @param result  执行结果，error 非空时可为 null
     * @param started 开始时间（毫秒时间戳）
     * @param error   本次执行抛出的异常，成功时为 null
     */
    void recordImport(Long fileId, SyncApplyResult result, long started, RuntimeException error);

    /**
     * 记录初始化清零（正式区）
     *
     * @param result  清零结果，error 非空时可为 null
     * @param started 开始时间（毫秒时间戳）
     * @param error   本次执行抛出的异常，成功时为 null
     */
    void recordBootstrap(SyncBootstrapResult result, long started, RuntimeException error);

    /**
     * 同步记录分页（不含明细与提示项长文本）
     *
     * @param query 分页与筛选条件
     * @return 记录分页结果
     */
    EasyPageResult<SyncLogListDTO> page(SyncLogQuery query);

    /**
     * 同步记录详情（含明细与提示项 JSON）
     *
     * @param id 记录主键
     * @return 记录详情
     */
    SyncLogDetailDTO detail(Long id);
}
