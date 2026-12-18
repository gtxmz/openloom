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

/**
 * {@code FlowEngineService} 拆分后的内部数据载体（原内部类/record 原样迁出）。
 */
class FlowTypes {

    /**
         * 实例 + 定义（实例引用版本实时解析）的运行上下文（单次操作内复用，实例状态字段随写同步更新）。
         * <p>presetAssignees=本次提交携带的下一人工节点预指定处理人（nodeId→用户ID列表，可为null）：
         * 令牌推进到达「由上一节点指定人员」节点时按节点ID一次性消费（不落库），未命中则按该节点空匹配策略处理。</p>
         */
    record FlowCtx(SysFlowInstanceEntity instance, FlowDefinition def, Map<String, List<Long>> presetAssignees) {
    }

    /**
         * 基于待办任务的操作上下文（任务/节点/节点记录/人工节点属性）
         */
    record OpCtx(FlowCtx flow, SysFlowTaskEntity task, SysFlowNodeInstanceEntity nodeInstance,
                         FlowNode node, FlowNodeProps.Manual manualProps) {
    }

    /**
         * 发起结果内部载体
         *
         * @param instanceId      流程实例ID
         * @param initiatorTaskId 发起人待办任务ID（仅 PENDING_INITIATOR 模式生成）
         */
    record StartOutcome(Long instanceId, Long initiatorTaskId) {
    }

    /**
         * 子实例退回联动上下文（父实例 + 父定义 + 父侧子流程节点）
         *
         * @param instance 父实例
         * @param def      父流程定义
         * @param subNode  父侧子流程节点
         */
    record SyncParentCtx(SysFlowInstanceEntity instance, FlowDefinition def, FlowNode subNode) {
    }

    /**
         * 逐级审批链段状态
         *
         * @param approved 本链段已审批通过的用户ID集合（含当前审批人）
         * @param rounds   本链段已产生的轮次数（至少1）
         */
    record LevelChainState(Set<Long> approved, int rounds) {
    }
}
