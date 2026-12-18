package com.openloom.core.controller.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.ai.AiRunBizDeleteDTO;
import com.openloom.core.domain.ai.AiRunCreateDTO;
import com.openloom.core.domain.ai.AiRunDetailDTO;
import com.openloom.core.domain.ai.AiRunFinishDTO;
import com.openloom.core.domain.ai.AiRunListDTO;
import com.openloom.core.domain.ai.AiRunQuery;
import com.openloom.core.domain.ai.AiRunStartDTO;
import com.openloom.core.domain.ai.AiRunStatsDTO;
import com.openloom.core.domain.ai.AiRunStatsQuery;
import com.openloom.core.domain.ai.AiRunStepBatchDTO;
import com.openloom.core.service.ai.IAiRunService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

/**
 * AI生成任务
 *
 */
@Controller
@Mapping("/aiRun")
@Post
public class AiRunController {
    /**
     * AI生成任务服务
     */
    @Inject
    protected IAiRunService aiRunService;

    /**
     * 创建生成任务并返回场景策略
     *
     * @param dto 创建入参
     * @return 任务启动信息
     */
    @Mapping("/create")
    @SuperAdmin
    public AiRunStartDTO create(@Validated @NotNull(message = "参数不能为null") AiRunCreateDTO dto) {
        return aiRunService.create(dto);
    }

    /**
     * 批量写入步骤（按任务id+序号幂等）
     *
     * @param dto 步骤批写入参
     */
    @Mapping("/saveSteps")
    @SuperAdmin
    public void saveSteps(@Validated @NotNull(message = "参数不能为null") AiRunStepBatchDTO dto) {
        aiRunService.saveSteps(dto);
    }

    /**
     * 结束任务（正常结束、失败、中断、超时统一入口）
     *
     * @param dto 结束入参
     */
    @Mapping("/finish")
    @SuperAdmin
    public void finish(@Validated @NotNull(message = "参数不能为null") AiRunFinishDTO dto) {
        aiRunService.finish(dto);
    }

    /**
     * 分页查询生成任务列表
     *
     * @param query 查询条件
     * @return 任务分页列表
     */
    @Mapping("/list")
    @SuperAdmin
    public EasyPageResult<AiRunListDTO> list(AiRunQuery query) {
        return aiRunService.getPageList(query);
    }

    /**
     * 查询任务详情（含步骤全量）
     *
     * @param id 任务id
     * @return 任务详情
     */
    @Mapping("/get")
    @SuperAdmin
    public AiRunDetailDTO get(@NotNull(message = "id不能为空") Long id) {
        return aiRunService.getDetail(id);
    }

    /**
     * 查询业务对象最近一次未正常结束的任务（默认只看已中断，includeRunning=true 时含执行中）
     *
     * @param sceneKey       场景键
     * @param bizType        业务类型
     * @param bizId          业务对象id
     * @param includeRunning 是否包含执行中任务
     * @return 最近一次未正常结束的任务
     */
    @Mapping("/last")
    @SuperAdmin
    public AiRunListDTO last(@NotBlank(message = "场景键不能为空") String sceneKey,
                             @NotBlank(message = "业务类型不能为空") String bizType,
                             @NotNull(message = "业务对象id不能为空") Long bizId,
                             Boolean includeRunning) {
        return aiRunService.getLastInterrupted(sceneKey, bizType, bizId, Boolean.TRUE.equals(includeRunning));
    }

    /**
     * 清空业务对象的全部生成任务记录（含步骤）
     *
     * @param dto 清空入参
     * @return 删除的任务条数
     */
    @Mapping("/deleteByBiz")
    @SuperAdmin
    @Log(module = "AI生成任务", businessType = BusinessType.DELETE)
    public Integer deleteByBiz(@Validated @NotNull(message = "参数不能为null") AiRunBizDeleteDTO dto) {
        return aiRunService.deleteByBiz(dto.getSceneKey(), dto.getBizType(), dto.getBizId());
    }

    /**
     * 统计时间窗内生成任务的运行指标
     *
     * @param query 统计条件
     * @return 运行统计结果
     */
    @Mapping("/stats")
    @SuperAdmin
    public AiRunStatsDTO stats(@Validated AiRunStatsQuery query) {
        return aiRunService.stats(query);
    }
}
