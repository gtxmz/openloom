package com.openloom.core.service.perm;

import com.openloom.core.domain.flow.definition.FlowNodeProps.FieldPerm;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 人工节点字段权限运行时：把节点配置翻译成「哪些字段可写」，并在提交时兜底校验越权改动
 */
public interface IFieldPermService {
    /**
     * 解析首屏可写字段（任务表单下发用）
     * <p>ctx 为数据库当前行，含动态规则时前端拿到配置后需自行按用户改动重新求值；
     * 提交时服务端以合并后的上下文兜底校验。</p>
     *
     * @param fieldPerm 节点字段权限配置（调用方须先判空：null 表示节点未启用，走历史全放开分支）
     * @param modelId   业务数据模型ID（取字段类型用于值归一化）
     * @param ctx       求值上下文（数据库当前行）
     * @param fieldKeys 候选字段集合（主表字段 + 流程标题虚拟字段 + 子表模型code）
     * @param roleIds   当前用户角色ID集合，可为 null/空（等价于只看基线）
     * @return 可写字段集合（EDITABLE ∪ REQUIRED，保持入参顺序）
     */
    List<String> resolveEditableFields(FieldPerm fieldPerm, Long modelId, Map<String, Object> ctx,
                                       Collection<String> fieldKeys, Collection<String> roleIds);

    /**
     * 解析当前用户在本次提交上下文下「不可填写」的字段键（隐藏或只读）
     * <p>供模型必填校验使用：用户在节点权限下看不到或改不了的字段跳过必填拦截，
     * 避免节点隐藏/只读与模型必填叠加造成流程死锁（物理 NOT NULL 仍是最后防线）。</p>
     *
     * @param fieldPerm  节点字段权限配置；为 null 时返回空集合（节点未启用权限，不做跳过）
     * @param modelId    业务数据模型ID
     * @param dataId     业务数据ID（可为 null：首次发起）
     * @param instanceId 流程实例ID（非 null=任务渠道，基准行含编辑流程暂存值；null=发起/流程编辑渠道）
     * @param data       本次提交数据（与基准行合并后参与条件求值）
     * @return 不可填写字段键集合：主表为 fieldKey，子表列为 {@code 子模型code$列fieldKey}
     */
    Set<String> resolveUneditableFields(FieldPerm fieldPerm, Long modelId, Long dataId, Long instanceId,
                                        Map<String, Object> data);

    /**
     * 只校验不裁剪（人工节点同意/暂存/重提、发起与流程编辑提交共用）
     * <p>覆盖隐藏字段出现在载荷、只读字段值变化、明细行增删改越权、隐藏/只读列越权与必填缺失，
     * 违规聚合后整单拒绝。派生字段豁免。</p>
     *
     * @param fieldPerm       节点字段权限配置（非 null）
     * @param modelId         业务数据模型ID
     * @param dataId          业务数据ID（可为 null：首次发起）
     * @param instanceId      流程实例ID（非 null=任务渠道，基准行含编辑流程暂存值；null=发起/流程编辑渠道，取业务行）
     * @param data            提交数据（key=列名，子表明细 key=子表模型code）
     * @param validateRequired 是否校验必填（暂存传 false）
     */
    void validate(FieldPerm fieldPerm, Long modelId, Long dataId, Long instanceId,
                  Map<String, Object> data, boolean validateRequired);

    /**
     * 校验提交数据并按权限过滤（人工节点同意/暂存共用）
     * <p>先执行 {@link #validate}（违规整单拒绝，而不是静默丢弃——静默过滤会让用户
     * 「提交成功但改动没生效」，排查成本极高），再按权限过滤落库作为第二道保险。</p>
     * <p>派生字段豁免：值由前端联动脚本按其他字段算出（如金额=数量×单价），只读也允许随联动结果落库。</p>
     *
     * @param fieldPerm       节点字段权限配置（非 null）
     * @param modelId         业务数据模型ID
     * @param dataId          业务数据ID
     * @param instanceId      流程实例ID（编辑流程渠道以暂存值为校验基准，与任务页所见一致）
     * @param data            提交数据
     * @param validateRequired 是否校验必填（暂存传 false）
     * @return 过滤后的落库数据；提交为空时返回空 Map（仍已执行必填校验）
     */
    Map<String, Object> validateAndFilter(FieldPerm fieldPerm, Long modelId, Long dataId, Long instanceId,
                                          Map<String, Object> data, boolean validateRequired);
}
