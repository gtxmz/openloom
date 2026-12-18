package com.openloom.core.service.impl.flow;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.ConcurrentModifyException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.bizData.BizChildDataCreateDTO;
import com.openloom.core.domain.bizData.BizChildDataSyncDTO;
import com.openloom.core.domain.bizData.BizDataSaveResult;
import com.openloom.core.domain.bizData.SysBizFlowRelEntity;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.ContentKind;
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.flow.*;
import com.openloom.core.domain.flow.definition.FlowConditionVars;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowEdge;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.flow.proxy.SysFlowInstanceEntityProxy;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.event.FlowInstanceEvent;
import com.openloom.core.event.FlowTaskEvent;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.impl.bizData.ModelRequiredValidator;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.file.IFileCleanupService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.notice.INoticeService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ConditionExprValidator;
import com.openloom.core.service.impl.bizDesign.ContentSanitizer;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranListener;
import org.noear.solon.data.tran.TranUtils;
import org.noear.solon.expression.snel.SnEL;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.impl.perm.FieldPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.kernel.base.CompEntity;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import lombok.extern.slf4j.Slf4j;
import static com.openloom.core.service.impl.flow.FlowStaticSupport.*;
import static com.openloom.core.service.impl.flow.FlowTypes.*;

/**
 * {@code FlowEngineService} 拆分协作类：FormContext 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class FlowFormContextService extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> {

    @Inject
    private FlowContextSupport contextService;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IFieldPermService fieldPermService;
    @Inject
    private ModelRequiredValidator modelRequiredValidator;
    @Inject
    private BizScriptExecutor scriptExecutor;

    /**
         * 保存表单数据；数据为空时不处理。两条互斥分支：
         * <ul>
         *   <li>人工/开始节点配置了 fieldPerm：由字段权限决定可写范围（先校验越权改动再过滤落库），
         *       formFields 为历史字段无配置入口，不再叠加</li>
         *   <li>其余情况：按节点可编辑字段白名单（开始节点 Start.formFields / 人工节点 Manual.formFields）过滤，
         *       白名单为空时全量保存提交数据</li>
         * </ul>
         *
         * @param ctx     运行上下文
         * @param node    当前节点（开始/人工）
         * @param data    表单数据（可为null）
         * @param version 前端加载表单时的乐观锁基线版本号
         * @param validateRequired 是否校验节点必填字段（同意/重提为true，暂存为false）
         * @param removedFileIds 本次从表单移除的附件ID（保存成功后清理，编辑渠道审批通过后清理）；可为空
         * @return 写入后的版本号；未写库（数据为空或过滤后无可落库内容）返回 null
         */
    Long saveFormData(FlowCtx ctx, FlowNode node, Map<String, Object> data, Long version, boolean validateRequired,
                              List<Long> removedFileIds) {

        var handler = contextService.registry().get(node.getType());
        //字段权限优先（人工/开始节点配置了 fieldPerm 时由字段权限决定可写范围）；
        //退回重提交沿用开始节点字段权限：与首次发起同一套配置，ctx=库行merge提交，未变的只读值放行
        var fieldPerm = handler.fieldPerm(node);
        if (fieldPerm != null) {
            //同意与暂存共用本方法，避免暂存写入提交时改不动的数据；
            //校验基准行随渠道取（编辑流程=暂存值，与任务页所见一致）
            var permitted = fieldPermService.validateAndFilter(fieldPerm,
                    ctx.instance().getModelId(), ctx.instance().getDataId(), ctx.instance().getId(), data,
                    validateRequired);
            return saveFormDataWithFields(ctx, node, permitted, null, version, removedFileIds,
                    validateRequired, fieldPerm, data);
        }
        //其余节点按 handler 声明的可编辑字段白名单过滤（未配置时全量保存提交数据）
        return saveFormDataWithFields(ctx, node, data, handler.editableFields(node), version, removedFileIds,
                validateRequired, null, data);
    
    }

    /**
         * 按指定白名单保存表单数据（提交/同意共用）
         *
         * @param ctx       运行上下文
         * @param node      当前节点
         * @param data      表单数据（可为null）
         * @param whitelist 可编辑字段白名单（为空表示节点未配置，全量保存 data 已有键；
         *                  字段权限分支传 null，因为可写范围已由 FieldPermService 过滤完成）
         * @param version   乐观锁基线版本号；模型存在版本列时必传，缺失由 updateDataRow 报错；
         *                  无版本列模型可为 null（跳过乐观锁按 id 直写），只改流程标题这类不落动态表的提交不受影响
         * @param removedFileIds 本次从表单移除的附件ID（保存成功后清理，编辑渠道审批通过后清理）；可为空
         * @param validateRequired 是否校验模型必填字段（同意/重提为true，暂存为false）
         * @param fieldPerm 节点字段权限配置（已配置时用于求值不可填写字段，未配置为 null）
         * @param submitted 原始提交数据（权限/白名单过滤前，供模型必填校验合并整行）
         * @return 写入后的版本号；未写库返回 null
         */
    Long saveFormDataWithFields(FlowCtx ctx, FlowNode node, Map<String, Object> data, List<String> whitelist,
                                        Long version, List<Long> removedFileIds, boolean validateRequired,
                                        FlowNodeProps.FieldPerm fieldPerm, Map<String, Object> submitted) {

        if (data == null || data.isEmpty()) {
            return null;
        }
        Map<String, Object> filtered;
        if (ListUtils.isEmpty(whitelist)) {
            //节点未配置可编辑字段：编辑已放开，全量保存提交数据（updateDataRow 自带物理列过滤，超集安全）
            filtered = data;
        } else {
            filtered = new LinkedHashMap<>();
            for (var field : whitelist) {
                if (data.containsKey(field)) {
                    filtered.put(field, data.get(field));
                }
            }
        }
        if (filtered.isEmpty()) {
            return null;
        }
        if (validateRequired) {
            validateModelRequired(ctx, submitted == null ? data : submitted, fieldPerm);
        }
        //基线非空由写入通道按模型有无版本列统一判定（无版本列模型忽略基线，有版本列缺失时报错）；
        //编辑流程渠道（实例有PENDING暂存）只合并进暂存、审批通过后生效，其余渠道业务行直写
        var newVersion = bizDataService.writeInstanceFormData(ctx.instance().getModelId(), ctx.instance().getDataId(),
                ctx.instance().getId(), filtered, version, removedFileIds);
        //保存后脚本：实际写库后触发，传只读副本（脚本对 data 的修改不回存，下游写走 db）
        scriptExecutor.runScripts(ctx.instance().getBusinessId(), BizDesignFieldConstants.EVENT_AFTER_SAVE,
                ctx.instance().getModelId(), ctx.instance().getDataId(), ctx.instance().getId(), node.getId(),
                new LinkedHashMap<>(filtered));
        return newVersion;
    
    }

    /**
         * 模型必填校验（同意/重提）：提交数据与当前表单整行（编辑流程为暂存值）合并后校验，
         * 避免节点白名单/字段权限过滤后只看局部字段造成误报。
         * <p>明细行按行 ID 与基准行逐行合并：前端隐藏/只读列可能不提交，直接整表覆盖会把库里的旧值弄丢。</p>
         *
         * @param ctx       运行上下文
         * @param submitted 原始提交数据（过滤前）
         * @param fieldPerm 节点字段权限配置，可为 null
         */
    void validateModelRequired(FlowCtx ctx, Map<String, Object> submitted, FlowNodeProps.FieldPerm fieldPerm) {

        var modelId = ctx.instance().getModelId();
        var dataId = ctx.instance().getDataId();
        var instanceId = ctx.instance().getId();
        var baseline = bizDataService.readInstanceFormData(modelId, dataId, instanceId).data();
        var merged = new LinkedHashMap<String, Object>();
        if (baseline != null) {
            merged.putAll(baseline);
        }
        if (submitted != null) {
            for (var entry : submitted.entrySet()) {
                var old = merged.get(entry.getKey());
                if (old instanceof List<?> oldRows && entry.getValue() instanceof List<?> newRows) {
                    merged.put(entry.getKey(), FlowStaticSupport.mergeRows(oldRows, newRows));
                } else {
                    merged.put(entry.getKey(), entry.getValue());
                }
            }
        }
        var uneditable = fieldPerm == null ? Set.<String>of()
                : fieldPermService.resolveUneditableFields(fieldPerm, modelId, dataId, instanceId, merged);
        modelRequiredValidator.validateFormData(modelId, merged, uneditable);
    
    }
}
