package com.openloom.core.service.impl.file;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.file.SysFileEntity;
import com.openloom.core.domain.file.proxy.SysFileContextEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.file.IFileCleanupService;
import com.openloom.core.service.file.IFileService;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 附件清理服务实现：保存/审批生效后删除已从表单移除的附件。
 * <p>与「上传组件删除即调接口」的区别在于清理时机——只有业务数据真正落库（保存成功、审批通过）
 * 才删除文件；取消编辑、审批驳回、任务暂存都不动原附件。删除前后各做一次校验，
 * 避免误删仍被引用或不属于当前数据的文件。</p>
 */
@Component
@Valid
@Slf4j
public class FileCleanupService extends BaseService<SysFileContextEntity, SysFileContextEntityProxy>
        implements IFileCleanupService {

    /**
     * 单次清理的附件数量上限：超出部分忽略，防止异常/伪造的大清单拖垮保存请求
     */
    private static final int MAX_CLEANUP_SIZE = 200;

    /**
     * 雪花ID最大位数：超过该长度的数字文本不当作附件ID，避免无谓的长整型解析
     */
    private static final int MAX_ID_LENGTH = 19;

    @Inject
    private IFileService fileService;

    @Override
    public void scheduleCleanup(List<Long> removedFileIds, FileContext ownContext, Map<String, Object> beforeRow,
                                Supplier<Map<String, Object>> afterRowLoader) {
        if (ownContext == null || ownContext.id() == null) {
            return;
        }
        var candidates = distinctIds(removedFileIds);
        if (candidates.isEmpty()) {
            return;
        }
        //归属校验必须在事务内完成：事务提交后上下文可能已被清理，无法再判断附件是否属于当前数据
        var beforeIds = collectFileIds(beforeRow);
        var verified = new ArrayList<Long>(candidates.size());
        for (var fileId : candidates) {
            var contexts = listContexts(fileId);
            var own = contexts.stream().anyMatch(context -> matchContext(context, ownContext));
            if (!owned(own, beforeIds.contains(fileId))) {
                log.warn("【附件清理】附件不属于当前业务上下文，跳过: fileId={}, context={}:{}",
                        fileId, ownContext.type(), ownContext.id());
                continue;
            }
            verified.add(fileId);
        }
        if (verified.isEmpty()) {
            return;
        }
        afterTranCommit(() -> cleanup(verified, ownContext, beforeIds, afterRowLoader));
    }

    /**
     * 事务提交后执行删除：先回读写入后的数据行复核，附件（含明细行内）仍被引用则跳过。
     *
     * @param fileIds         已通过归属校验的附件ID
     * @param ownContext      当前业务上下文
     * @param beforeIds       写入前数据行内出现的ID（用于识别页面/草稿上下文附件的归属）
     * @param afterRowLoader  写入后的数据行读取器（可为空）
     */
    private void cleanup(List<Long> fileIds, FileContext ownContext, Set<Long> beforeIds,
                         Supplier<Map<String, Object>> afterRowLoader) {
        Map<String, Object> afterRow;
        try {
            afterRow = afterRowLoader == null ? null : afterRowLoader.get();
        } catch (Exception e) {
            log.warn("【附件清理】回读写入后的数据行失败，本次跳过清理", e);
            return;
        }
        var afterIds = collectFileIds(afterRow);
        for (var fileId : fileIds) {
            try {
                if (afterIds.contains(fileId)) {
                    //复核：数据行（含明细）仍引用该附件，说明本次载荷并没有真正移除它（部分更新/字段过滤）
                    log.warn("【附件清理】写入后的数据行仍引用附件，跳过: fileId={}", fileId);
                    continue;
                }
                var contexts = listContexts(fileId);
                var own = contexts.stream().filter(context -> matchContext(context, ownContext)).toList();
                var action = decide(contexts, !own.isEmpty(), beforeIds.contains(fileId), ownContext);
                if (action == CleanupAction.SKIP) {
                    log.warn("【附件清理】附件上下文登记不匹配当前数据，跳过: fileId={}", fileId);
                    continue;
                }
                if (action == CleanupAction.UNBIND) {
                    //存量共享 fileId（旧版秒传复用）：只解除当前上下文登记，文件本体留给其他流程/页面
                    for (var context : own) {
                        deleteById(context.getId());
                    }
                    log.warn("【附件清理】附件被{}个上下文共享，仅解除当前上下文登记: fileId={}", contexts.size(), fileId);
                    continue;
                }
                if (!existsFile(fileId)) {
                    //幂等：期间已被其他操作删除
                    continue;
                }
                fileService.delete(fileId);
                deleteContexts(fileId);
            } catch (Exception e) {
                log.warn("【附件清理】附件删除失败，跳过: fileId={}", fileId, e);
            }
        }
    }

    /**
     * 清理动作：数据行已不再引用附件时，按上下文登记情况决定处理方式
     */
    enum CleanupAction {
        /** 删除文件本体与上下文登记 */
        DELETE_FILE,
        /** 仅解除当前上下文登记（存量共享 fileId，文件本体仍被其他上下文引用） */
        UNBIND,
        /** 跳过（上下文已变化或不属于当前数据） */
        SKIP
    }

    /**
     * 归属判定：附件须登记在当前业务上下文，或出现在写入前的数据行快照中。
     * <p>旧行引用是动态页面/历史数据的兜底：动态页附件登记在页面上下文（PAGE），
     * 数据行对它的引用是唯一能证明归属的证据；上下文非空但不属于当前数据时，
     * 仍需旧行引用才放行（跨数据共享由 {@link #decide} 拦截）。</p>
     *
     * @param ownMatched  上下文登记是否命中当前业务上下文
     * @param inBeforeRow 是否出现在写入前的数据快照中
     * @return true=允许进入清理流程
     */
    static boolean owned(boolean ownMatched, boolean inBeforeRow) {
        return ownMatched || inBeforeRow;
    }

    /**
     * 按上下文登记情况决定清理动作：多个上下文只解绑不删文件（保护存量共享 fileId）。
     *
     * @param contexts    该附件的上下文登记
     * @param ownMatched  是否存在当前业务上下文的登记
     * @param inBeforeRow 是否出现在写入前的数据快照中
     * @param ownContext  当前业务上下文
     * @return 清理动作
     */
    static CleanupAction decide(List<SysFileContextEntity> contexts, boolean ownMatched,
                                boolean inBeforeRow, FileContext ownContext) {
        if (ownMatched) {
            //当前数据有登记：多个上下文只解绑自己那条，文件本体留给其他流程/页面
            return contexts.size() > 1 ? CleanupAction.UNBIND : CleanupAction.DELETE_FILE;
        }
        if (contexts.stream().anyMatch(context -> isForeignBizData(context, ownContext))) {
            //上下文属于另一条业务数据：存量共享 fileId，删文件会波及对方
            return CleanupAction.SKIP;
        }
        if (contexts.isEmpty()) {
            return CleanupAction.DELETE_FILE;
        }
        //非业务数据上下文（动态页面/草稿）且旧数据行确实引用过：单上下文可删，多上下文保守跳过
        return contexts.size() == 1 && inBeforeRow ? CleanupAction.DELETE_FILE : CleanupAction.SKIP;
    }

    /**
     * 是否为「另一条业务数据」的上下文登记（存量共享 fileId 的识别依据）
     *
     * @param record     上下文登记
     * @param ownContext 当前业务上下文
     * @return true=属于其他业务数据行
     */
    static boolean isForeignBizData(SysFileContextEntity record, FileContext ownContext) {
        return FileContextType.BIZ_DATA.name().equals(record.getContextType()) && !matchContext(record, ownContext);
    }

    /**
     * 去重并截断候选附件ID
     *
     * @param fileIds 原始附件ID列表（可空）
     * @return 去空、去重后的列表，最多 {@link #MAX_CLEANUP_SIZE} 个
     */
    static List<Long> distinctIds(List<Long> fileIds) {
        if (ListUtils.isEmpty(fileIds)) {
            return List.of();
        }
        var ids = new LinkedHashSet<Long>();
        for (var fileId : fileIds) {
            if (fileId == null) {
                continue;
            }
            ids.add(fileId);
            if (ids.size() >= MAX_CLEANUP_SIZE) {
                break;
            }
        }
        return new ArrayList<>(ids);
    }

    private List<SysFileContextEntity> listContexts(Long fileId) {
        return query(context -> context.fileId().eq(fileId)).toList();
    }

    private boolean existsFile(Long fileId) {
        return db.queryable(SysFileEntity.class).where(file -> file.id().eq(fileId)).any();
    }

    private void deleteContexts(Long fileId) {
        delete(context -> context.fileId().eq(fileId));
    }

    static boolean matchContext(SysFileContextEntity record, FileContext ownContext) {
        return ownContext.type().name().equals(record.getContextType())
                && ownContext.id().equals(record.getContextId());
    }

    /**
     * 深度收集数据行中出现的所有数值型ID（含明细行、JSON文本字段）
     *
     * @param row 数据行（可空）
     * @return 行内出现的ID集合
     */
    static Set<Long> collectFileIds(Map<String, Object> row) {
        var ids = new HashSet<Long>();
        if (row == null) {
            return ids;
        }
        collectIds(row, ids);
        return ids;
    }

    private static void collectIds(Object value, Set<Long> ids) {
        if (value == null) {
            return;
        }
        if (value instanceof Number number) {
            ids.add(number.longValue());
            return;
        }
        if (value instanceof CharSequence text) {
            collectTextIds(text.toString(), ids);
            return;
        }
        if (value instanceof Map<?, ?> map) {
            for (var item : map.values()) {
                collectIds(item, ids);
            }
            return;
        }
        if (value instanceof Collection<?> collection) {
            for (var item : collection) {
                collectIds(item, ids);
            }
            return;
        }
        if (value.getClass().isArray()) {
            var length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                collectIds(Array.get(value, i), ids);
            }
        }
    }

    /**
     * 从文本值中提取ID：JSON文本（数组/对象）按结构解析，其余按整串数字识别。
     * 业务数据行的数组字段既可能是 List，也可能是序列化后的 JSON 文本。
     *
     * @param text 文本值
     * @param ids  ID集合（就地追加）
     */
    private static void collectTextIds(String text, Set<Long> ids) {
        var trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        var first = trimmed.charAt(0);
        if (first == '[' || first == '{') {
            try {
                collectIds(JsonUtils.deserialize(trimmed, Object.class), ids);
                return;
            } catch (Exception ignored) {
                //非合法JSON：按普通文本处理
            }
        }
        if (trimmed.length() > MAX_ID_LENGTH) {
            return;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (!Character.isDigit(trimmed.charAt(i))) {
                return;
            }
        }
        try {
            ids.add(Long.parseLong(trimmed));
        } catch (NumberFormatException ignored) {
            //纯数字但超出长整型范围：与附件ID无关
        }
    }
}
