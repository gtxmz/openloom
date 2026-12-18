package com.openloom.core.service.task;

import java.util.Optional;

/**
 * 定时任务执行协调层：决定「这一份计划由哪个节点执行」。
 * <p>单机实现恒认领且不落表；集群实现以 sys_job_fire 唯一键 + 条件更新抢占，
 * 并通过 Redis 锁实现 concurrent=false 的跨节点互斥。</p>
 */
public interface IJobCoordinator {
    /**
     * 申请某份计划的执行权
     *
     * @param trigger 触发意图
     * @return 认领成功返回凭证；已被他节点认领或已完成返回空
     */
    Optional<JobClaim> claim(JobTrigger trigger);

    /**
     * 标记漏执行：计划行登记为 MISSED，不自动执行
     *
     * @param trigger 触发意图
     */
    void markMisfired(JobTrigger trigger);

    /**
     * 认领后进入执行态（CLAIMED → RUNNING），供排障界面区分排队与运行中
     *
     * @param claim 认领凭证
     */
    void markRunning(JobClaim claim);

    /**
     * 收尾：成功置 SUCCESS，失败按尝试次数进入 RETRY（指数退避）或 FAILED
     *
     * @param claim    认领凭证
     * @param success  是否成功
     * @param error    失败原因（成功时为空）
     * @param resultRef 结果引用（任务执行日志ID）
     */
    void finish(JobClaim claim, boolean success, String error, Long resultRef);

    /**
     * 标记本次计划被并发保护跳过（终态，不参与重试）
     *
     * @param claim  认领凭证
     * @param reason 跳过原因
     */
    void skip(JobClaim claim, String reason);

    /**
     * 抢占任务运行锁（concurrent=false 时使用）
     *
     * @param jobKey    任务标识
     * @param nodeScope 执行范围标识（ALL_NODES 按节点隔离）
     * @return 是否抢到
     */
    boolean tryLockRun(String jobKey, String nodeScope);

    /**
     * 释放任务运行锁
     *
     * @param jobKey    任务标识
     * @param nodeScope 执行范围标识
     */
    void unlockRun(String jobKey, String nodeScope);

    /**
     * 续租认领租约：长任务执行期间定期刷新 lockExpireTime，避免被补偿扫描误判为失联而回收重跑
     *
     * @param claim 认领凭证
     * @return 续租成功；认领已失效（被回收或被其他节点接管）返回 false
     */
    boolean renew(JobClaim claim);

    /**
     * 认领租约时长（秒），续租间隔由调用方按该值派生
     *
     * @return 租约时长（秒）
     */
    long claimLeaseSeconds();
}
