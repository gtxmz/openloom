package com.openloom.core.service.dataflow;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.FlowRunSpec;
import com.openloom.core.domain.dataflow.SysDataFlowPreviewDTO;
import com.openloom.core.domain.dataflow.SysDataFlowPreviewResultDTO;
import com.openloom.core.domain.dataflow.SysDataFlowRunDTO;
import com.openloom.core.domain.dataflow.SysDataFlowRunLogDTO;
import com.openloom.core.domain.dataflow.SysDataFlowRunNodeDTO;
import com.openloom.core.domain.dataflow.SysDataFlowRunQuery;
import com.openloom.core.domain.dataflow.SysDataFlowRunResultDTO;
import com.openloom.core.domain.dataflow.SysDataFlowTestResultDTO;
import com.openloom.core.domain.dataflow.SysDataFlowTestRunDTO;

import java.util.List;

/**
 * 数据处理流运行服务：试运行、宿主定义运行（动态接口/定时任务共用）、取消与运行记录查询。
 *
 * @since 0.0.1
 */
public interface IDataFlowRunService {
    /**
     * 试运行：以内联草稿定义执行，写节点转 dry-run，不落运行实例
     *
     * @param dto 试运行请求
     * @return 试运行结果（节点状态/样例/日志/变量快照）
     */
    SysDataFlowTestResultDTO testRun(SysDataFlowTestRunDTO dto);

    /**
     * 节点预览：按单个节点的当前配置取少量数据（限行/限时、只读、缺变量按 NULL 绑定并回告），
     * 不落运行实例；仅支持无上游输入、非写、声明可预览的节点
     *
     * @param dto 预览请求
     * @return 预览结果（列结构 + 样例行 + 缺失变量）
     */
    SysDataFlowPreviewResultDTO preview(SysDataFlowPreviewDTO dto);

    /**
     * 正式运行：按宿主提供的定义执行，落运行实例与节点记录
     *
     * @param spec 运行规格（宿主归属 + 定义 + 触发上下文）
     * @return 运行结果（含输出数据与变量快照）
     */
    SysDataFlowRunResultDTO runDefinition(FlowRunSpec spec);

    /**
     * 异步运行：立即落 RUNNING 运行记录并提交后台执行，返回运行实例ID
     *
     * @param spec 运行规格
     * @return 运行实例ID
     */
    default Long runDefinitionAsync(FlowRunSpec spec) {
        throw new BusinessException("当前运行服务实现不支持异步执行");
    }

    /**
     * 请求取消运行（批次边界生效）
     *
     * @param runId 运行实例ID
     * @return 找到运行上下文并发出取消返回 true
     */
    boolean cancel(Long runId);

    /**
     * 分页查询运行记录
     *
     * @param query 查询条件
     * @return 分页结果
     */
    EasyPageResult<SysDataFlowRunDTO> getPageList(SysDataFlowRunQuery query);

    /**
     * 查询运行记录详情
     *
     * @param id 运行实例ID
     * @return 详情
     */
    SysDataFlowRunDTO getById(Long id);

    /**
     * 查询运行实例的节点级记录（时间轴）
     *
     * @param runId 运行实例ID
     * @return 节点记录清单（按执行序号）
     */
    List<SysDataFlowRunNodeDTO> getNodes(Long runId);

    /**
     * 查询运行日志（支持按游标增量拉取）
     *
     * @param runId   运行实例ID
     * @param afterId 日志ID游标（返回该ID之后的日志；为空返回全量上限内日志）
     * @return 日志清单（按ID升序）
     */
    List<SysDataFlowRunLogDTO> getLogs(Long runId, Long afterId);

    /**
     * 读取节点样例数据正文
     *
     * @param nodeRecordId 节点级记录ID（sys_data_flow_run_node.id）
     * @return 样例 JSON 文本；无样例或已过保留期返回 null
     */
    String readSample(Long nodeRecordId);
}
