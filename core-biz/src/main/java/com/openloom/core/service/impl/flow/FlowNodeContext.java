package com.openloom.core.service.impl.flow;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.FlowPrevAssigneeDTO;
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.SysFlowNodeInstanceEntity;
import com.openloom.core.domain.flow.SysFlowTaskEntity;
import com.openloom.core.domain.flow.SysFlowTokenEntity;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowEdge;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.event.IEventBusService;

import java.util.List;
import java.util.Map;

/**
 * 工作流节点执行上下文：承载实例/令牌/节点与引擎公共能力。
 * <p>由引擎构造注入；节点实现只使用本上下文提供的能力与依赖，禁止自行获取 Bean。
 * 无令牌场景（如人工手动作废直达作废节点）token 为 null，令牌ID通过 {@link #tokenId()} 读取。</p>
 */
public class FlowNodeContext {
    private final FlowTokenService tokenService;
    private final FlowContextSupport ctxSupport;
    private final FlowNotifyService notifyService;
    private final FlowTypes.FlowCtx flowCtx;
    private final SysFlowTokenEntity token;
    private final Long explicitTokenId;
    private final FlowNode node;
    private final Long prevActor;

    FlowNodeContext(FlowTokenService tokenService, FlowContextSupport ctxSupport, FlowNotifyService notifyService,
                    FlowTypes.FlowCtx flowCtx, SysFlowTokenEntity token,
                    Long explicitTokenId, FlowNode node, Long prevActor) {
        this.tokenService = tokenService;
        this.ctxSupport = ctxSupport;
        this.notifyService = notifyService;
        this.flowCtx = flowCtx;
        this.token = token;
        this.explicitTokenId = explicitTokenId;
        this.node = node;
        this.prevActor = prevActor;
    }

    public SysFlowInstanceEntity instance() {
        return flowCtx.instance();
    }

    public FlowDefinition def() {
        return flowCtx.def();
    }

    public FlowNode node() {
        return node;
    }

    public SysFlowTokenEntity token() {
        return token;
    }

    /**
     * 当前令牌ID（无令牌时为构造时显式传入的ID，二者均可为 null）
     *
     * @return 令牌ID或 null
     */
    public Long tokenId() {
        return token != null ? token.getId() : explicitTokenId;
    }

    public Long prevActor() {
        return prevActor;
    }

    public Map<String, List<Long>> presetAssignees() {
        return flowCtx.presetAssignees();
    }

    public EasyEntityQuery db() {
        return ctxSupport.db();
    }

    public FlowAssigneeResolver assigneeResolver() {
        return ctxSupport.assigneeResolver;
    }

    public FlowScriptAssistant scriptAssistant() {
        return ctxSupport.scriptAssistant;
    }

    public BizScriptExecutor scriptExecutor() {
        return ctxSupport.scriptExecutor;
    }

    public IBizDataService bizDataService() {
        return ctxSupport.bizDataService;
    }

    public IBizDesignService bizDesignService() {
        return ctxSupport.bizDesignService;
    }

    public FlowOrgRefResolver orgRefResolver() {
        return ctxSupport.orgRefResolver;
    }

    public IEventBusService eventBusService() {
        return ctxSupport.eventBusService;
    }

    public IFieldPermService fieldPermService() {
        return ctxSupport.fieldPermService;
    }

    /**
     * 让指定令牌继续推进
     *
     * @param target     令牌
     * @param prevActor  上一动作人
     */
    public void proceed(SysFlowTokenEntity target, Long prevActor) {
        tokenService.advance(flowCtx, target, prevActor);
    }

    /**
     * 沿当前节点首条出边移动当前令牌并继续推进
     */
    public void moveAlongFirstEdge() {
        tokenService.moveAlongFirstEdge(flowCtx, token, node, prevActor);
    }

    /**
     * 沿当前节点首条出边移动当前令牌并继续推进（指定透传给目标节点的动作人）
     *
     * @param actor 下一动作人
     */
    public void moveAlongFirstEdge(Long actor) {
        tokenService.moveAlongFirstEdge(flowCtx, token, node, actor);
    }

    /**
     * 当前令牌沿指定边移动并继续推进
     *
     * @param edge  目标边
     * @param actor 下一动作人
     */
    public void moveTo(FlowEdge edge, Long actor) {
        tokenService.moveTo(flowCtx, token, edge, actor);
    }

    /**
     * 为当前节点新增执行记录（令牌ID取当前令牌）
     *
     * @param state 节点记录状态
     * @return 已落库的节点执行记录
     */
    public SysFlowNodeInstanceEntity addNodeInstance(String state) {
        return ctxSupport.addNodeInstance(instance().getId(), node, state, tokenId());
    }

    /**
     * 为当前节点新增执行记录（指定令牌ID）
     *
     * @param state   节点记录状态
     * @param tokenId 令牌ID（可为 null）
     * @return 已落库的节点执行记录
     */
    public SysFlowNodeInstanceEntity addNodeInstance(String state, Long tokenId) {
        return ctxSupport.addNodeInstance(instance().getId(), node, state, tokenId);
    }

    public void completeNodeInstance(Long nodeInstanceId) {
        ctxSupport.completeNodeInstance(nodeInstanceId);
    }

    public void updateNodeInstanceState(Long nodeInstanceId, String state) {
        ctxSupport.updateNodeInstanceState(nodeInstanceId, state);
    }

    public void consumeToken(Long tokenId) {
        ctxSupport.consumeToken(tokenId);
    }

    public SysFlowTokenEntity createToken(String nodeId, String state, List<String> activatedEdgeIds) {
        return ctxSupport.createToken(instance().getId(), nodeId, state, activatedEdgeIds);
    }

    public long countAliveTokens() {
        return ctxSupport.countAliveTokens(instance().getId());
    }

    public List<String> parseActivatedEdges(String json) {
        return ctxSupport.parseActivatedEdges(json);
    }

    public void refreshCurrentNodes() {
        notifyService.refreshCurrentNodes(flowCtx);
    }

    /**
     * 为当前节点新增操作记录（节点ID/名称取当前节点）
     *
     * @param action     动作
     * @param operatorId 操作人ID（系统动作为 null）
     * @param comment    意见
     * @param extra      扩展JSON
     */
    public void addRecord(String action, Long operatorId, String comment, String extra) {
        ctxSupport.addRecord(instance().getId(), node.getId(), node.getName(), operatorId, action, comment, extra);
    }

    public void publishTaskEvent(BusinessType type, String action, Long taskId, Long assigneeId, Long operatorId) {
        ctxSupport.publishTaskEvent(type, action, flowCtx, taskId, node.getName(), assigneeId, operatorId);
    }

    public void publishInstanceEvent(BusinessType type, String action, Long operatorId) {
        ctxSupport.publishInstanceEvent(type, action, flowCtx, operatorId);
    }

    public String detailRoutePath() {
        return ctxSupport.detailRoutePath(instance());
    }

    public void finishInstance(String state) {
        notifyService.finishInstance(flowCtx, state);
    }

    public void failInstance(String message) {
        notifyService.failInstance(flowCtx, node, message);
    }

    public void updateInstanceState(String state) {
        notifyService.updateInstanceState(flowCtx, state);
    }

    public void materializeCc(String nodeId, List<Long> userIds) {
        notifyService.materializeCc(instance().getId(), nodeId, userIds);
    }

    public void notifyTaskArrived(SysFlowTaskEntity task) {
        notifyService.notifyTaskArrived(flowCtx, node, task);
    }

    public SysFlowNodeInstanceEntity createManualRound(List<Long> assignees, FlowNodeProps.Manual props) {
        return tokenService.createManualRound(flowCtx, node, assignees, props, tokenId());
    }

    public Map<String, Object> buildConditionVars(Long actor) {
        return tokenService.buildConditionVars(instance(), actor);
    }

    public Long subprocessInitiatorId(FlowNodeProps.Subprocess props) {
        return tokenService.subprocessInitiatorId(flowCtx, props, node, prevActor);
    }

    public SysFlowInstanceEntity findReusableChild() {
        return tokenService.findReusableChild(flowCtx, node, token);
    }

    public Long createChildForNode(FlowNodeProps.Subprocess props, SysBizWorkflowEntity subWorkflow,
                                   String subTitle, Long initiatorId, boolean sync) {
        return tokenService.createChildForNode(flowCtx, token, node, props, subWorkflow, subTitle, initiatorId, sync);
    }

    public Long reuseChildForNode(FlowNodeProps.Subprocess props, SysFlowInstanceEntity child, boolean sync) {
        return tokenService.reuseChildForNode(flowCtx, token, props, child, sync);
    }

    public void rollbackFromSubprocess(SysFlowNodeInstanceEntity nodeInstance, Exception cause) {
        tokenService.rollbackFromSubprocess(flowCtx, token, node, nodeInstance, prevActor, cause);
    }
}
