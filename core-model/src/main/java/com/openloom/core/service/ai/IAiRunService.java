package com.openloom.core.service.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.ai.AiRunCreateDTO;
import com.openloom.core.domain.ai.AiRunDetailDTO;
import com.openloom.core.domain.ai.AiRunFinishDTO;
import com.openloom.core.domain.ai.AiRunListDTO;
import com.openloom.core.domain.ai.AiRunQuery;
import com.openloom.core.domain.ai.AiRunStartDTO;
import com.openloom.core.domain.ai.AiRunStatsDTO;
import com.openloom.core.domain.ai.AiRunStatsQuery;
import com.openloom.core.domain.ai.AiRunStepBatchDTO;

/**
 * AI生成任务服务
 */
public interface IAiRunService {
    /**
     * 创建生成任务（校验场景与模型能力，返回场景策略供前端启动循环）
     *
     * @param dto 创建入参
     * @return 任务启动信息
     */
    AiRunStartDTO create(AiRunCreateDTO dto);

    /**
     * 批量写入步骤（按任务id+序号幂等，并回写任务步数与token累计）
     *
     * @param dto 步骤批写入参
     */
    void saveSteps(AiRunStepBatchDTO dto);

    /**
     * 结束任务（正常结束、失败、中断、超时统一入口）
     *
     * @param dto 结束入参
     */
    void finish(AiRunFinishDTO dto);

    /**
     * 分页查询任务列表
     *
     * @param query 查询条件
     * @return 任务分页列表
     */
    EasyPageResult<AiRunListDTO> getPageList(AiRunQuery query);

    /**
     * 查询任务详情（含步骤全量）
     *
     * @param id 任务id
     * @return 任务详情
     */
    AiRunDetailDTO getDetail(Long id);

    /**
     * 查询业务对象最近一次未正常结束的任务（重进页面时提示上次中断位置）
     *
     * @param sceneKey       场景键
     * @param bizType        业务类型
     * @param bizId          业务对象id
     * @param includeRunning 是否同时包含执行中任务（面板重进时需要识别刷新遗留的运行记录）
     * @return 最近的未正常结束任务，没有则返回 null
     */
    AiRunListDTO getLastInterrupted(String sceneKey, String bizType, Long bizId, boolean includeRunning);

    /**
     * 清空业务对象的全部生成任务记录（含步骤）
     *
     * @param sceneKey 场景键
     * @param bizType  业务类型
     * @param bizId    业务对象id
     * @return 删除的任务条数
     */
    Integer deleteByBiz(String sceneKey, String bizType, Long bizId);

    /**
     * 统计时间窗内生成任务的运行指标（总览、状态/场景/失败归因分布与按天趋势）
     *
     * @param query 统计条件
     * @return 运行统计结果
     */
    AiRunStatsDTO stats(AiRunStatsQuery query);
}
