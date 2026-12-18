package com.openloom.core.service.impl.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.ai.AiModelTypeEnum;
import com.openloom.core.domain.ai.AiRunCreateDTO;
import com.openloom.core.domain.ai.AiRunDetailDTO;
import com.openloom.core.domain.ai.AiRunFailCategoryEnum;
import com.openloom.core.domain.ai.AiRunFinishDTO;
import com.openloom.core.domain.ai.AiRunListDTO;
import com.openloom.core.domain.ai.AiRunQuery;
import com.openloom.core.domain.ai.AiRunStartDTO;
import com.openloom.core.domain.ai.AiRunStatsDTO;
import com.openloom.core.domain.ai.AiRunStatsDailyDTO;
import com.openloom.core.domain.ai.AiRunStatsFailDTO;
import com.openloom.core.domain.ai.AiRunStatsQuery;
import com.openloom.core.domain.ai.AiRunStatsRowDTO;
import com.openloom.core.domain.ai.AiRunStatsSceneDTO;
import com.openloom.core.domain.ai.AiRunStatsStatusDTO;
import com.openloom.core.domain.ai.AiRunStatsSummaryDTO;
import com.openloom.core.domain.ai.AiRunStatusEnum;
import com.openloom.core.domain.ai.AiRunStepBatchDTO;
import com.openloom.core.domain.ai.AiRunStepDTO;
import com.openloom.core.domain.ai.AiRunStepListDTO;
import com.openloom.core.domain.ai.AiSceneSnapshotDTO;
import com.openloom.core.domain.ai.SysAiRunEntity;
import com.openloom.core.domain.ai.SysAiRunStepEntity;
import com.openloom.core.domain.ai.proxy.SysAiRunEntityProxy;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.ai.IAiModelService;
import com.openloom.core.service.ai.IAiRunService;
import com.openloom.core.service.ai.IAiSceneService;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * AI生成任务服务
 */
@XSlf4j
@Component
@Valid
public class AiRunService extends BaseService<SysAiRunEntity, SysAiRunEntityProxy> implements IAiRunService, TableSyncProvider {
    /**
     * 僵尸任务判定阈值：最后活动时间超过该时长仍为执行中，视为已失效
     */
    private static final Duration STALE_AFTER = Duration.ofMinutes(10);

    /**
     * 单次统计允许加载的最大任务行数，超出时要求缩小时间范围
     */
    private static final int STATS_MAX_ROWS = 50_000;

    /**
     * 统计时间窗最大跨度（天）
     */
    private static final int STATS_MAX_SPAN_DAYS = 90;

    /**
     * 统计时间窗默认跨度（天）
     */
    private static final int STATS_DEFAULT_SPAN_DAYS = 7;

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysAiRunEntity.class, SysAiRunStepEntity.class};

    /**
     * 场景配置服务
     */
    @Inject
    protected IAiSceneService aiSceneService;
    /**
     * 模型配置服务
     */
    @Inject
    protected IAiModelService aiModelService;

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Transaction
    public AiRunStartDTO create(AiRunCreateDTO dto) {
        var scene = aiSceneService.getEnabledByKey(dto.getSceneKey());
        AssertUtils.notNull(scene, "场景[" + dto.getSceneKey() + "]不存在或已停用");
        //生成任务只读取已发布版本快照，未发布的草稿改动不下发
        var published = aiSceneService.getPublishedSnapshot(scene.getId());
        AssertUtils.notNull(published, "场景[" + dto.getSceneKey() + "]尚未发布版本，请先在 AI 场景管理 → 版本历史中发布后再生成");
        var snapshotModelId = published.getModelId();
        var modelId = dto.getModelId() != null ? dto.getModelId() : snapshotModelId;
        AssertUtils.notNull(modelId, "未指定模型，且场景[" + scene.getSceneKey() + "]未配置默认模型");
        var model = aiModelService.getById(modelId);
        AssertUtils.notNull(model, "模型ID[" + modelId + "]不存在");
        AssertUtils.isTrue(model.getType() == AiModelTypeEnum.DIALOG, "生成任务只能使用对话模型");
        AssertUtils.isTrue(Boolean.TRUE.equals(model.getEnabled()), "模型[" + model.getName() + "]已停用");
        AssertUtils.isTrue(Boolean.TRUE.equals(model.getSupportTools()),
                "模型[" + model.getName() + "]未开启工具调用能力，请在模型配置中开启后重试");

        var run = new SysAiRunEntity();
        run.setId(IdUtils.getId());
        run.setSceneKey(dto.getSceneKey());
        run.setBizType(dto.getBizType());
        run.setBizId(dto.getBizId());
        run.setPrompt(dto.getPrompt());
        run.setModelId(model.getId());
        run.setModelName(model.getModelName());
        run.setStatus(AiRunStatusEnum.RUNNING);
        run.setStepCount(0);
        run.setInputTokens(0);
        run.setOutputTokens(0);
        var startedAt = LocalDateTime.now();
        run.setStartedAt(startedAt);
        run.setLastActiveAt(startedAt);
        run.setSceneVersion(published.getVersion());
        if (dto.getParentRunId() != null) {
            var parent = queryById(dto.getParentRunId());
            AssertUtils.notNull(parent, "父任务ID[" + dto.getParentRunId() + "]不存在");
            run.setParentRunId(dto.getParentRunId());
        }
        insert(run);

        var result = new AiRunStartDTO();
        result.setRunId(run.getId());
        result.setSceneKey(run.getSceneKey());
        result.setBizType(run.getBizType());
        result.setBizId(run.getBizId());
        result.setModelId(model.getId());
        result.setModelName(model.getModelName());
        result.setSystemPrompt(published.getSystemPrompt());
        result.setMaxSteps(published.getMaxSteps());
        result.setMaxTokensPerRun(published.getMaxTokensPerRun());
        result.setToolWhitelist(published.getToolWhitelist());
        result.setPolicyJson(published.getPolicyJson());
        result.setContextWindow(model.getContextWindow());
        result.setSupportTools(model.getSupportTools());
        result.setSupportStream(model.getSupportStream());
        result.setParentRunId(run.getParentRunId());
        result.setSequence(resolveSequence(run.getParentRunId()));
        return result;
    }

    @Override
    @Transaction
    public void saveSteps(AiRunStepBatchDTO dto) {
        AssertUtils.notNull(queryById(dto.getRunId()), "任务ID[" + dto.getRunId() + "]不存在");
        var seqs = dto.getSteps().stream().map(AiRunStepDTO::getSeq).toList();
        var exists = db.queryable(SysAiRunStepEntity.class)
                .where(step -> {
                    step.runId().eq(dto.getRunId());
                    step.seq().in(seqs);
                })
                .toList()
                .stream()
                .collect(Collectors.toMap(SysAiRunStepEntity::getSeq, step -> step, (a, b) -> a));
        for (var stepDto : dto.getSteps()) {
            var entity = exists.get(stepDto.getSeq());
            if (entity == null) {
                entity = new SysAiRunStepEntity();
                entity.setId(IdUtils.getId());
                entity.setRunId(dto.getRunId());
                entity.setSeq(stepDto.getSeq());
                applyStep(entity, stepDto);
                db.insertable(entity).executeRows();
            } else {
                applyStep(entity, stepDto);
                db.updatable(entity).executeRows();
            }
        }
        //有步骤写入即视为有活动，刷新任务心跳供僵尸任务收口使用（仅执行中任务）
        updatable(run -> {
            run.id().eq(dto.getRunId());
            run.status().eq(AiRunStatusEnum.RUNNING);
        }).setColumns(run -> run.lastActiveAt().set(LocalDateTime.now())).executeRows();
        refreshRunStat(dto.getRunId());
    }

    @Override
    @Transaction
    public void finish(AiRunFinishDTO dto) {
        AssertUtils.isTrue(dto.getStatus() != AiRunStatusEnum.RUNNING, "结束状态不能为执行中");
        var run = queryById(dto.getRunId());
        AssertUtils.notNull(run, "任务ID[" + dto.getRunId() + "]不存在");
        var endedAt = LocalDateTime.now();
        //条件更新：仅执行中任务可结束，重复提交（含与僵尸任务收口并发）静默忽略
        var affected = updatable(item -> {
                    item.id().eq(dto.getRunId());
                    item.status().eq(AiRunStatusEnum.RUNNING);
                })
                .setColumns(item -> {
                    item.status().set(dto.getStatus());
                    item.endedAt().set(endedAt);
                    item.lastActiveAt().set(endedAt);
                    if (dto.getStepCount() != null) {
                        item.stepCount().set(dto.getStepCount());
                    }
                    if (dto.getInputTokens() != null) {
                        item.inputTokens().set(dto.getInputTokens());
                    }
                    if (dto.getOutputTokens() != null) {
                        item.outputTokens().set(dto.getOutputTokens());
                    }
                    if (dto.getFailCategory() != null) {
                        item.failCategory().set(dto.getFailCategory());
                    }
                    if (dto.getErrorMessage() != null) {
                        item.errorMessage().set(dto.getErrorMessage());
                    }
                })
                .executeRows();
        if (affected == 0) {
            log.info("任务[{}]已结束或已被收口，忽略本次结束上报", dto.getRunId());
        }
    }

    @Override
    public EasyPageResult<AiRunListDTO> getPageList(AiRunQuery query) {
        sweepStaleRuns();
        var page = query(run -> {
            run.sceneKey().eq(query.getSceneKey());
            run.bizType().eq(query.getBizType());
            run.bizId().eq(query.getBizId());
            run.status().eq(query.getStatus());
        }).orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(run -> Select.of(AiRunListDTO.class, run.FETCHER.allFields()))
                .toPageResult(query.getPageNum(), query.getPageSize());
        page.getData().forEach(this::markStale);
        return page;
    }

    @Override
    @Nullable
    public AiRunDetailDTO getDetail(Long id) {
        var detail = queryById(id, AiRunDetailDTO.class);
        if (detail == null) {
            return null;
        }
        detail.setSteps(db.queryable(SysAiRunStepEntity.class)
                .where(step -> step.runId().eq(id))
                .orderBy(step -> step.seq().asc())
                .select(AiRunStepListDTO.class)
                .toList());
        return detail;
    }

    @Override
    @Nullable
    public AiRunListDTO getLastInterrupted(String sceneKey, String bizType, Long bizId, boolean includeRunning) {
        if (sceneKey == null || bizType == null || bizId == null) {
            return null;
        }
        sweepStaleRuns();
        var result = query(run -> {
            run.sceneKey().eq(sceneKey);
            run.bizType().eq(bizType);
            run.bizId().eq(bizId);
            if (includeRunning) {
                run.status().in(List.of(AiRunStatusEnum.INTERRUPTED, AiRunStatusEnum.RUNNING));
            } else {
                run.status().eq(AiRunStatusEnum.INTERRUPTED);
            }
        }).orderBy(run -> run.startedAt().desc())
                .select(AiRunListDTO.class)
                .firstOrNull();
        markStale(result);
        return result;
    }

    @Override
    @Transaction
    public Integer deleteByBiz(String sceneKey, String bizType, Long bizId) {
        var runIds = db.queryable(SysAiRunEntity.class)
                .where(run -> {
                    run.sceneKey().eq(sceneKey);
                    run.bizType().eq(bizType);
                    run.bizId().eq(bizId);
                })
                .toList()
                .stream()
                .map(SysAiRunEntity::getId)
                .toList();
        if (runIds.isEmpty()) {
            return 0;
        }
        for (var batch : ListUtils.splitList(runIds, 500)) {
            db.deletable(SysAiRunStepEntity.class)
                    .where(step -> step.runId().in(batch))
                    .executeRows();
        }
        for (var batch : ListUtils.splitList(runIds, 500)) {
            db.deletable(SysAiRunEntity.class)
                    .where(run -> run.id().in(batch))
                    .executeRows();
        }
        return runIds.size();
    }

    @Override
    public AiRunStatsDTO stats(AiRunStatsQuery query) {
        AssertUtils.notNull(query, "统计查询参数不能为空");
        var end = query.getEndTime() == null ? LocalDateTime.now() : query.getEndTime();
        var start = query.getStartTime() == null ? end.minusDays(STATS_DEFAULT_SPAN_DAYS) : query.getStartTime();
        AssertUtils.isFalse(start.isAfter(end), "开始时间不能晚于结束时间");
        AssertUtils.isTrue(Duration.between(start, end).toDays() <= STATS_MAX_SPAN_DAYS,
                "统计时间跨度不能超过" + STATS_MAX_SPAN_DAYS + "天");
        //统计口径与列表一致：先收口僵尸任务，避免长时间无活动的执行中记录影响成功率
        sweepStaleRuns();
        //多取一行用于判断是否超出统计上限，避免先 count 再查询
        var rows = db.queryable(SysAiRunEntity.class)
                .where(run -> {
                    run.startedAt().ge(start);
                    run.startedAt().le(end);
                    if (query.getSceneKey() != null && !query.getSceneKey().isBlank()) {
                        run.sceneKey().eq(query.getSceneKey());
                    }
                })
                .orderBy(run -> run.startedAt().asc())
                .limit(0, STATS_MAX_ROWS + 1)
                .select(AiRunStatsRowDTO.class)
                .toList();
        AssertUtils.isTrue(rows.size() <= STATS_MAX_ROWS,
                "统计范围内的任务数超过" + STATS_MAX_ROWS + "条，请缩小时间范围");

        var overall = new RunAccumulator();
        var statusCounts = new EnumMap<AiRunStatusEnum, Long>(AiRunStatusEnum.class);
        var failCounts = new EnumMap<AiRunFailCategoryEnum, Long>(AiRunFailCategoryEnum.class);
        var sceneAggs = new LinkedHashMap<String, RunAccumulator>();
        var dailyAggs = new TreeMap<LocalDate, RunAccumulator>();
        long inputSum = 0;
        long outputSum = 0;
        for (var row : rows) {
            overall.add(row);
            if (row.getStatus() != null) {
                statusCounts.merge(row.getStatus(), 1L, Long::sum);
            }
            if (row.getFailCategory() != null) {
                failCounts.merge(row.getFailCategory(), 1L, Long::sum);
            }
            inputSum += row.getInputTokens() == null ? 0 : row.getInputTokens();
            outputSum += row.getOutputTokens() == null ? 0 : row.getOutputTokens();
            sceneAggs.computeIfAbsent(row.getSceneKey() == null ? "" : row.getSceneKey(), key -> new RunAccumulator())
                    .add(row);
            if (row.getStartedAt() != null) {
                dailyAggs.computeIfAbsent(row.getStartedAt().toLocalDate(), key -> new RunAccumulator()).add(row);
            }
        }

        var summary = new AiRunStatsSummaryDTO();
        summary.setTotal(overall.total);
        summary.setRunning(countOf(statusCounts, AiRunStatusEnum.RUNNING));
        summary.setSucceeded(countOf(statusCounts, AiRunStatusEnum.SUCCEEDED));
        summary.setFailed(countOf(statusCounts, AiRunStatusEnum.FAILED));
        summary.setTimeout(countOf(statusCounts, AiRunStatusEnum.TIMEOUT));
        summary.setInterrupted(countOf(statusCounts, AiRunStatusEnum.INTERRUPTED));
        summary.setSuccessRate(overall.successRate());
        summary.setAvgSteps(overall.avgSteps());
        summary.setAvgDurationMs(overall.avgDurationMs());
        summary.setInputTokens(inputSum);
        summary.setOutputTokens(outputSum);

        var statusStats = new ArrayList<AiRunStatsStatusDTO>(AiRunStatusEnum.values().length);
        for (var status : AiRunStatusEnum.values()) {
            var item = new AiRunStatsStatusDTO();
            item.setStatus(status);
            item.setCount(countOf(statusCounts, status));
            item.setRate(overall.rate(item.getCount()));
            statusStats.add(item);
        }

        var sceneStats = new ArrayList<AiRunStatsSceneDTO>(sceneAggs.size());
        for (var entry : sceneAggs.entrySet()) {
            var item = new AiRunStatsSceneDTO();
            item.setSceneKey(entry.getKey());
            item.setCount(entry.getValue().total);
            item.setSucceeded(entry.getValue().succeeded);
            item.setSuccessRate(entry.getValue().successRate());
            item.setAvgSteps(entry.getValue().avgSteps());
            item.setAvgDurationMs(entry.getValue().avgDurationMs());
            sceneStats.add(item);
        }
        sceneStats.sort(Comparator.comparingLong((AiRunStatsSceneDTO item) -> item.getCount()).reversed()
                .thenComparing(AiRunStatsSceneDTO::getSceneKey));

        long failTotal = failCounts.values().stream().mapToLong(Long::longValue).sum();
        var failStats = new ArrayList<AiRunStatsFailDTO>(failCounts.size());
        for (var entry : failCounts.entrySet()) {
            var item = new AiRunStatsFailDTO();
            item.setFailCategory(entry.getKey());
            item.setCount(entry.getValue());
            item.setRate(failTotal == 0 ? 0D : (double) entry.getValue() / failTotal);
            failStats.add(item);
        }
        failStats.sort(Comparator.comparingLong((AiRunStatsFailDTO item) -> item.getCount()).reversed()
                .thenComparing(item -> item.getFailCategory().name()));

        var dailyStats = new ArrayList<AiRunStatsDailyDTO>(dailyAggs.size());
        for (var entry : dailyAggs.entrySet()) {
            var item = new AiRunStatsDailyDTO();
            item.setDay(entry.getKey().toString());
            item.setTotal(entry.getValue().total);
            item.setSucceeded(entry.getValue().succeeded);
            item.setFailed(entry.getValue().failed);
            item.setSuccessRate(entry.getValue().successRate());
            item.setAvgDurationMs(entry.getValue().avgDurationMs());
            dailyStats.add(item);
        }

        var result = new AiRunStatsDTO();
        result.setSummary(summary);
        result.setStatusStats(statusStats);
        result.setSceneStats(sceneStats);
        result.setFailStats(failStats);
        result.setDailyStats(dailyStats);
        return result;
    }

    /**
     * 读取状态计数（未出现时返回 0）
     *
     * @param counts 状态计数表
     * @param status 状态
     * @return 任务数
     */
    private long countOf(EnumMap<AiRunStatusEnum, Long> counts, AiRunStatusEnum status) {
        return counts.getOrDefault(status, 0L);
    }

    /**
     * 统计聚合累加器
     */
    private static final class RunAccumulator {
        /**
         * 任务总数
         */
        private long total;
        /**
         * 成功任务数
         */
        private long succeeded;
        /**
         * 失败任务数（含超时与中断）
         */
        private long failed;
        /**
         * 执行中任务数
         */
        private long running;
        /**
         * 步骤数合计
         */
        private long stepsSum;
        /**
         * 耗时合计毫秒
         */
        private long durationSum;
        /**
         * 参与耗时聚合的任务数
         */
        private long durationCount;

        /**
         * 累加一条任务精简行
         *
         * @param row 统计用精简行
         */
        void add(AiRunStatsRowDTO row) {
            total++;
            if (row.getStatus() != null) {
                switch (row.getStatus()) {
                    case SUCCEEDED -> succeeded++;
                    case RUNNING -> running++;
                    default -> failed++;
                }
            }
            stepsSum += row.getStepCount() == null ? 0 : row.getStepCount();
            if (row.getStartedAt() != null && row.getEndedAt() != null) {
                durationSum += Math.max(0L, Duration.between(row.getStartedAt(), row.getEndedAt()).toMillis());
                durationCount++;
            }
        }

        /**
         * 平均耗时毫秒（仅已结束任务参与）
         *
         * @return 平均耗时毫秒
         */
        long avgDurationMs() {
            return durationCount == 0 ? 0L : durationSum / durationCount;
        }

        /**
         * 平均步数
         *
         * @return 平均步数
         */
        double avgSteps() {
            return total == 0 ? 0D : (double) stepsSum / total;
        }

        /**
         * 成功率（成功数 / 已结束任务数，执行中不计入分母）
         *
         * @return 成功率（0~1）
         */
        double successRate() {
            var finished = total - running;
            return finished == 0 ? 0D : (double) succeeded / finished;
        }

        /**
         * 计算占比
         *
         * @param count 该分组任务数
         * @return 占比（0~1）
         */
        double rate(long count) {
            return total == 0 ? 0D : (double) count / total;
        }
    }

    /**
     * 回写任务步数与token累计（仅精确usage参与）
     *
     * @param runId 任务id
     */
    private void refreshRunStat(Long runId) {
        var steps = db.queryable(SysAiRunStepEntity.class)
                .where(step -> step.runId().eq(runId))
                .toList();
        var inputSum = steps.stream().mapToInt(step -> step.getInputTokens() == null ? 0 : step.getInputTokens()).sum();
        var outputSum = steps.stream().mapToInt(step -> step.getOutputTokens() == null ? 0 : step.getOutputTokens()).sum();
        var count = steps.size();
        updatable(item -> item.id().eq(runId))
                .setColumns(item -> {
                    item.stepCount().set(count);
                    item.inputTokens().set(inputSum);
                    item.outputTokens().set(outputSum);
                })
                .executeRows();
    }

    /**
     * 收口僵尸任务：把长时间无活动的执行中任务一次性置为中断
     * <p>单条条件 UPDATE，命中 status+last_active_at 索引，不加载实体；
     * 升级前遗留的无活动时间记录按开始时间兜底判定，避免永久停留在执行中。</p>
     */
    private void sweepStaleRuns() {
        var threshold = LocalDateTime.now().minus(STALE_AFTER);
        var affected = updatable(run -> {
                    run.status().eq(AiRunStatusEnum.RUNNING);
                    run.or(() -> {
                        run.lastActiveAt().lt(threshold);
                        run.or(() -> {
                            run.lastActiveAt().isNull();
                            run.startedAt().lt(threshold);
                        });
                    });
                })
                .setColumns(run -> {
                    run.status().set(AiRunStatusEnum.INTERRUPTED);
                    run.endedAt().set(LocalDateTime.now());
                    run.errorMessage().set("长时间无活动，自动标记为中断");
                })
                .executeRows();
        if (affected > 0) {
            log.warn("已收口僵尸AI生成任务 {} 条（超过 {} 分钟无活动）", affected, STALE_AFTER.toMinutes());
        }
    }

    /**
     * 标记疑似失效：执行中但最后活动时间超过阈值（阈值只在后端维护，前端不自行推算）
     *
     * @param item 任务列表项
     */
    private void markStale(AiRunListDTO item) {
        if (item == null || item.getStatus() != AiRunStatusEnum.RUNNING) {
            return;
        }
        var threshold = LocalDateTime.now().minus(STALE_AFTER);
        item.setStale(item.getLastActiveAt() == null || item.getLastActiveAt().isBefore(threshold));
    }

    /**
     * 沿父任务链计算续跑层级（首轮为1）
     *
     * @param parentRunId 父任务id
     * @return 续跑层级
     */
    private int resolveSequence(Long parentRunId) {
        var depth = 1;
        var current = parentRunId;
        //父链最多追溯 100 层，避免异常数据导致无限循环
        while (current != null && depth < 100) {
            var parent = queryById(current);
            if (parent == null) {
                break;
            }
            depth += 1;
            current = parent.getParentRunId();
        }
        return depth;
    }

    /**
     * 把步骤入参的非空字段写入实体（避免分批上报时清空已有结果）
     *
     * @param entity  步骤实体
     * @param stepDto 步骤入参
     */
    private void applyStep(SysAiRunStepEntity entity, AiRunStepDTO stepDto) {
        entity.setKind(stepDto.getKind());
        if (stepDto.getName() != null) {
            entity.setName(stepDto.getName());
        }
        if (stepDto.getTitle() != null) {
            entity.setTitle(stepDto.getTitle());
        }
        if (stepDto.getSummary() != null) {
            entity.setSummary(stepDto.getSummary());
        }
        if (stepDto.getPayload() != null) {
            entity.setPayload(stepDto.getPayload());
        }
        if (stepDto.getStatus() != null) {
            entity.setStatus(stepDto.getStatus());
        }
        if (stepDto.getStartedAt() != null) {
            entity.setStartedAt(stepDto.getStartedAt());
        }
        if (stepDto.getEndedAt() != null) {
            entity.setEndedAt(stepDto.getEndedAt());
        }
        if (stepDto.getDurationMs() != null) {
            entity.setDurationMs(stepDto.getDurationMs());
        }
        if (stepDto.getInputTokens() != null) {
            entity.setInputTokens(stepDto.getInputTokens());
        }
        if (stepDto.getOutputTokens() != null) {
            entity.setOutputTokens(stepDto.getOutputTokens());
        }
        if (stepDto.getErrorMessage() != null) {
            entity.setErrorMessage(stepDto.getErrorMessage());
        }
        if (stepDto.getContent() != null) {
            entity.setContent(stepDto.getContent());
        }
        if (stepDto.getReasoning() != null) {
            entity.setReasoning(stepDto.getReasoning());
        }
        if (stepDto.getInput() != null) {
            entity.setInputPayload(stepDto.getInput());
        }
    }
}
