package com.openloom.core.service.bizData;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.bizData.BizChildDataCreateDTO;
import com.openloom.core.domain.bizData.BizDataDeleteSubmitDTO;
import com.openloom.core.domain.bizData.BizChildDataSyncDTO;
import com.openloom.core.domain.bizData.BizDataEditSubmitDTO;
import com.openloom.core.domain.bizData.BizDataFilter;
import com.openloom.core.domain.bizData.BizDataOrder;
import com.openloom.core.domain.bizData.BizDataPageQuery;
import com.openloom.core.domain.bizData.BizDataSaveDTO;
import com.openloom.core.domain.bizData.BizDataSaveDraftDTO;
import com.openloom.core.domain.bizData.BizDataSaveResult;
import com.openloom.core.domain.bizData.BizInstanceFormData;
import com.openloom.core.domain.bizData.BizStartFormDTO;
import com.openloom.core.domain.bizData.SysBizBatchRuleEntity;
import com.openloom.core.domain.bizDesign.ModelColumnDTO;
import com.openloom.core.domain.bizDesign.ModelStructureDiffDTO;
import com.openloom.core.domain.bizDesign.ModelSyncResultDTO;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicIndex;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 通用业务数据运行时：数据模型 → 动态建表 → 按模型配置读写业务数据
 */
public interface IBizDataService {
    /**
     * 乐观锁版本号列名（动态表内置列，由服务端管理，不参与业务字段白名单）
     */
    String VERSION_COLUMN = "version";

    /**
     * 从数据行取乐观锁版本号：随 {@link #readDataRow} 一并返回，作为前端提交时的 CAS 基线
     *
     * @param row 数据行，可为 null
     * @return 版本号；行不存在或列缺失时返回 null
     */
    static Long versionOf(Map<String, Object> row) {
        //ID 列跨数据库返回类型不一，按 Number 安全转换（与 BizDataService.toLong 口径一致）
        return row != null && row.get(VERSION_COLUMN) instanceof Number number ? number.longValue() : null;
    }

    /**
     * 按模型字段同步物理表（不存在则建表并创建配置的索引，存在则增补缺失列并自动执行无损的字符串扩容，不做删改）
     * 表名 = 模型code（全局唯一由保存模型时的校验保证）
     * DDL 由 DynamicTableFacade 按当前数据库方言生成（支持 MySQL/Oracle/PG/SQLServer 等 13 种数据库）
     * <p>表已存在时缩减/类型变更类改型与索引不做自动变更（可能丢数据或长时间锁表），只返回比对结论与待执行 SQL 交管理员评估</p>
     *
     * @param modelId 数据模型ID
     * @return 同步结果（是否新建表、新增/扩容的列、索引比对结论与待手工执行的 SQL）
     */
    ModelSyncResultDTO syncTable(Long modelId);

    /**
     * 查询模型对应的物理列清单（内置列 + 模型字段列），供索引配置选择列与保存时校验
     *
     * @param modelId 数据模型ID
     * @return 物理列清单，含展示名与是否可建索引
     */
    List<ModelColumnDTO> getModelColumns(Long modelId);

    /**
     * 判断物理表是否已存在（保存模型时防止与系统表/遗留表冲突）
     *
     * @param tableName 物理表名
     * @return true=物理表已存在
     */
    boolean physicalTableExists(String tableName);

    /**
     * 判断模型物理表是否落后于字段配置（红点口径：表未建/缺列/存在孤儿列/列类型有差异均算）
     *
     * @param modelId 数据模型ID
     * @return true=存在未同步变更
     */
    boolean isModelTableOutdated(Long modelId);

    /**
     * 查询模型定义对应的物理列全集（内置列 + 模型字段列，已按加密策略放大长度），供结构差异展示比对
     *
     * @param modelId 数据模型ID
     * @return 建表/补列用的列定义全集
     */
    List<DynamicColumn> modelTableColumns(Long modelId);

    /**
     * 查询模型定义对应的物理索引全集（已按物理列校正列名大小写），供结构差异展示比对
     *
     * @param modelId 数据模型ID
     * @return 索引定义全集，未配置时为空列表
     * @throws com.openloom.common.exception.ArgumentException 索引配置引用了不存在/不可索引的列时抛出
     */
    List<DynamicIndex> modelTableIndexes(Long modelId);

    /**
     * 查询模型定义与数据库实际表/视图结构的差异（只读，不执行任何变更）
     * <p>列差异与红点判定同源，保证红点亮时一定能看到对应差异项；索引差异不参与红点</p>
     *
     * @param modelId 数据模型ID
     * @return 结构差异；外部只读模型返回 applicable=false
     */
    ModelStructureDiffDTO structureDiff(Long modelId);

    /**
     * 业务数据分页（自动追加逻辑删除过滤；租户/公司隔离业务追加公司过滤）
     *
     * @param query 分页与筛选/排序条件
     * @return 分页结果，Clob 大文本列已归一化为字符串
     */
    EasyPageResult<Map<String, Object>> page(BizDataPageQuery query);

    /**
     * 流式读取模型全量数据（导出专用）：单条 SELECT 游标逐批回调，不把结果集一次性载入内存。
     * <p>按数据库方言决定是否把连接临时提升到可重复读：游标语义不稳定的方言（PG 族/DB2）在
     * READ COMMITTED 下每次 FETCH 取新快照，中途提交的数据会混入结果，必须提隔离级别才能拿到
     * 自洽视图；其余方言语句级读一致性本身即固定快照，不做额外处理。需要事务的方言在读取结束后
     * 立即回滚并复位连接，避免污染连接池。</p>
     * <p>返回的是原始行（未走 {@link #applyRowPipeline} 后处理），由调用方按批处理，便于与钩子、
     * 列投影等导出逻辑共用同一条管线。</p>
     *
     * @param query     查询条件（pageNum/pageSize 不参与，恒取全量）
     * @param fetchSize JDBC 每次从游标获取的行数（须为正数）
     * @param chunkSize 每批回调的行数（须为正数）
     * @param sink      批次消费者；抛异常即中断游标读取
     */
    void streamRows(BizDataPageQuery query, int fetchSize, int chunkSize, Consumer<List<Map<String, Object>>> sink);

    /**
     * 只读取数（查询脚本门面）：自动追加逻辑删除与租户过滤，筛选/排序列按模型字段白名单校验。
     *
     * @param modelId 数据模型ID
     * @param filters 筛选条件（可为空）
     * @param orders  排序条件（可为空，默认按id倒序）
     * @param offset  偏移量（null或负数按0）
     * @param limit   最大行数（null或非正数按全局硬上限）
     * @return 数据行列表（Clob已归一化、加密列已解密、数组列已反序列化）
     */
    List<Map<String, Object>> readRows(Long modelId, List<BizDataFilter> filters, List<BizDataOrder> orders,
                                       Integer offset, Integer limit);

    /**
     * 写回计算字段值（单条重算专用）：只更新目标列，不写审计列、不涨版本、不记变更日志，
     * 避免系统重算被记为人工修改。
     *
     * @param modelId  数据模型ID
     * @param recordId 业务数据行ID
     * @param values   计算字段值（key=字段键；非模型字段键忽略）
     */
    void updateCalcValues(Long modelId, Long recordId, Map<String, Object> values);

    /**
     * 只读取数计数（查询脚本门面）：自动追加逻辑删除与租户过滤。
     *
     * @param modelId 数据模型ID
     * @param filters 筛选条件（可为空）
     * @return 命中行数
     */
    long countRows(Long modelId, List<BizDataFilter> filters);

    /**
     * 关键字模糊取数（选择器 MODEL 方式读通道）：对指定字段 OR-LIKE，自动追加逻辑删除与租户过滤。
     * <p>字段经模型字段白名单校验；AES 加密列拒绝（密文不可子串匹配），Token 加密列按密文 pattern 匹配。</p>
     *
     * @param modelId       数据模型ID
     * @param keywordFields 关键字搜索字段（模型字段键）
     * @param keyword       关键字
     * @param offset        偏移量（null或负数按0）
     * @param limit         最大行数（null或非正数按全局硬上限）
     * @return 数据行列表（Clob已归一化、加密列已解密、数组列已反序列化）
     */
    List<Map<String, Object>> keywordRows(Long modelId, List<String> keywordFields, String keyword,
                                          Integer offset, Integer limit);

    /**
     * 关键字模糊计数（与 {@link #keywordRows} 同口径）
     *
     * @param modelId       数据模型ID
     * @param keywordFields 关键字搜索字段（模型字段键）
     * @param keyword       关键字
     * @return 命中行数
     */
    long keywordCount(Long modelId, List<String> keywordFields, String keyword);

    /**
     * 父级取值存在性批量判定（选择器逐级加载的 hasChildren）：返回在给定父级列上出现过的取值集合。
     * <p>库内一次去重查询，取值经模型字段白名单与加密拦截校验；AES 加密列不可等值比对，
     * 调用方需在方案保存阶段拦截。</p>
     *
     * @param modelId     数据模型ID
     * @param parentField 父级字段键
     * @param values      待判定的父级取值集合（内部按 500 分批）
     * @return 已作为父级出现过的取值文本集合
     */
    Set<String> existingParentValues(Long modelId, String parentField, Collection<?> values);

    /**
     * 结果行后处理管线（Clob 归一化 → 解密 → 数组反序列化 → 人名 → 流程列 → 对象引用回填）。
     * <p>模型直查与查询脚本结果共用，保证脚本取数与模型直查输出逐字段同口径。</p>
     *
     * @param modelId 数据模型ID
     * @param rows    数据行列表（原地处理，可为空集合）
     */
    void applyRowPipeline(Long modelId, List<Map<String, Object>> rows);

    /**
     * 业务数据详情（含内置字段）
     *
     * @param modelId 数据模型ID
     * @param id      数据ID
     * @return 详情行，数据不存在时报 404 业务异常
     */
    Map<String, Object> getDetail(Long modelId, Long id);

    /**
     * 读取业务数据单行（供工作流引擎/代码任务使用，含 Clob 归一化；一对多子表明细随行返回，key=子表模型code）
     *
     * @param modelId 数据模型ID
     * @param dataId  业务数据ID
     * @return 数据行Map（key=列名）；数据不存在时返回 null
     */
    Map<String, Object> readDataRow(Long modelId, Long dataId);

    /**
     * 读取流程实例的表单数据（编辑渠道感知）：实例有 PENDING 暂存行时返回暂存展示形态与暂存版本
     * （编辑流程审批通过前业务行保持旧值，办理中的表单以暂存为准）；否则返回业务行与业务行版本。
     * <p>与 {@link #readDataRow} 输出同形态（数组字段归一为列表、对象引用合成键实时回填），
     * 供任务表单/条件求值/审批人解析/字段权限等引擎读写点统一路由。</p>
     *
     * @param modelId    数据模型ID
     * @param dataId     业务数据ID
     * @param instanceId 流程实例ID
     * @return 表单数据（data/version/pendingEdit；pendingEdit 仅编辑流程在途为 true，发起草稿恒为 false）
     */
    BizInstanceFormData readInstanceFormData(Long modelId, Long dataId, Long instanceId);

    /**
     * 实例是否存在编辑流程暂存（status=PENDING）：即该数据的修改审批中、正式行尚未变化。
     * 供页面提示条等场景做轻量判定，不需要读取表单数据本体。
     *
     * @param instanceId 流程实例ID
     * @return true=编辑在途（暂存存在且未终结）
     */
    boolean hasPendingEdit(Long instanceId);

    /**
     * 读取业务数据行的创建时间（不过滤逻辑删除，供变更记录按行创建年份路由年表）
     *
     * @param modelId 数据模型ID
     * @param dataId  业务数据ID
     * @return 创建时间；数据行物理不存在时返回 null
     */
    LocalDateTime readDataCreateTime(Long modelId, Long dataId);

    /**
     * 批量查询业务数据行的单据号（待办列表等展示场景，动态表按模型分组查询）
     *
     * @param modelId 数据模型ID
     * @param dataIds 业务数据ID列表（去重后查询）
     * @return 数据ID->单据号（数据不存在或未生成单据号者缺键）；modelId或dataIds为空、或模型不存在时返回空Map
     */
    Map<Long, String> billNoMap(Long modelId, List<Long> dataIds);

    /**
     * 查询主表模型的子表模型key列表（子表物理表名；前端子表数据提交白名单用）
     *
     * @param mainModelId 主表模型ID
     * @return 子表模型code列表（按模型ID升序），无子表时返回空列表
     */
    List<String> getSubModelKeys(Long mainModelId);

    /**
     * 更新业务数据（仅模型字段白名单字段生效，自动更新审计字段；模型存在版本列时同步推进版本号）
     * <p>乐观锁可选：模型存在 version 列时以 {@code expectedVersion} 为条件做 CAS 并把版本推进到 +1，
     * 基线必须由调用方传入——服务端自己读到的是最新值，无法判断调用方手里的快照是否已过期；
     * 模型无 version 列（未勾选「版本」表类型）时跳过乐观锁按 id 直写，并发更新为最后写入者胜。</p>
     * <p>有版本列且基线落后时先做不相交合并判定：本次提交的字段与「基线之后别人实际改过的字段」没有交集，
     * 就用当前版本重放写入（用户不必重填整单）；有交集才报冲突。因此实际写入的版本号可能比
     * {@code expectedVersion} 大不止 1，调用方不能靠「基线 +1」推断，必须用返回值。</p>
     *
     * @param modelId         数据模型ID
     * @param dataId          业务数据ID
     * @param data            数据内容（key=列名）；为空时直接返回
     * @param expectedVersion 调用方读取数据行时的版本号（模型存在版本列时必填，无版本列时忽略）
     * @param instanceId      产生本次变更的流程实例ID（变更留痕归属）；直改等无实例来源传 null
     * @param removedFileIds  本次从表单移除的附件ID（保存成功后校验归属并清理）；可为空
     * @return 写入后的版本号；无版本列的模型返回 null；提交体过滤后无可落库内容时未写库，原样返回 {@code expectedVersion}
     * @throws com.openloom.common.exception.ConcurrentModifyException 模型存在版本列且与他人改动撞了同一字段，调用方须重新加载数据而非原地重试
     * @throws com.openloom.common.exception.UpdateException           数据行不存在或已删除
     */
    Long updateDataRow(Long modelId, Long dataId, Map<String, Object> data, Long expectedVersion, Long instanceId,
                       List<Long> removedFileIds);

    /**
     * 写入流程实例的表单数据（编辑渠道路由）：实例有 PENDING 暂存行时把载荷合并进暂存
     * （主表键归一化无变化跳过、子表code整体替换、暂存版本 CAS 推进），业务行零写入；
     * 实例无暂存行（建档流程/新增发起等）时走 {@link #updateDataRow} 直写业务行，原语义不变。
     *
     * @param modelId    数据模型ID
     * @param dataId     业务数据ID
     * @param instanceId 流程实例ID（变更留痕归属）
     * @param data       表单数据（key=列名，可含子表模型code键以整体替换明细）
     * @param version    提交携带的基线版本（编辑渠道=暂存版本；否则=业务行版本；无版本列模型可为null）
     * @param removedFileIds 本次从表单移除的附件ID（编辑渠道并入暂存，审批通过后清理）；可为空
     * @return 写入后的版本号（编辑渠道=暂存新版本；否则=业务行新版本；无实际变化时原样返回基线）
     * @throws com.openloom.common.exception.ConcurrentModifyException 基线版本已失效（暂存或业务行被并发推进）
     * @throws com.openloom.common.exception.UpdateException           数据行不存在或已删除（非编辑渠道）
     */
    Long writeInstanceFormData(Long modelId, Long dataId, Long instanceId, Map<String, Object> data, Long version,
                               List<Long> removedFileIds);

    /**
     * 编辑流程审批通过：把暂存载荷（仅意图键子集，避免覆盖审批期间他人对未提交字段的直改）
     * 写回业务行（复用 {@link #updateDataRow} 的版本 CAS / 不相交合并 / 变更留痕，留痕归属实例），
     * 随后暂存置 APPLIED；实例无暂存行时不动作（幂等，普通流程零行为变化）。
     * <p>必须在实例置 APPROVED 的同一事务内调用：写回失败（并发撞字段/数据行被删）整体回滚审批动作，
     * 由审批人重试。</p>
     *
     * @param instanceId 流程实例ID
     * @throws com.openloom.common.exception.ConcurrentModifyException 审批期间业务行被并发修改且撞了同一字段
     * @throws com.openloom.common.exception.UpdateException           业务数据行不存在或已删除
     */
    void applyInstanceFormData(Long instanceId);

    /**
     * 编辑流程非通过终态（作废/强制结束/异常终止）：暂存置 INVALID（留档不删），修改不再生效；
     * 实例无暂存行时不动作（幂等）
     *
     * @param instanceId 流程实例ID
     */
    void invalidateInstanceFormData(Long instanceId);

    /**
     * 判定流程实例的未生效数据渠道（删除流程时决定清理范围）：
     * <ul>
     *   <li>{@link CancelChannel#DRAFT}：存在活跃发起草稿行（业务行尚未建立）</li>
     *   <li>{@link CancelChannel#DELETE}：存在删除流程申请行（业务行保持原值，仅放弃本次删除）</li>
     *   <li>{@link CancelChannel#EDIT}：存在编辑流程暂存行（业务行保持旧值，仅放弃本次修改）</li>
     *   <li>{@link CancelChannel#CREATED}：以上皆无，新增数据已入库（删除业务行）</li>
     * </ul>
     * <p>必须在删除草稿行/删除申请行/暂存行之前调用，否则一律退化为 CREATED。</p>
     *
     * @param instanceId 流程实例ID
     * @return 删除渠道
     */
    CancelChannel resolveCancelChannel(Long instanceId);

    /**
     * 实例是否为删除流程（按 instanceId 查删除申请行，任意状态）：供事件订阅等异步链路识别删除渠道，
     * 避免审批通过执行删除后行已置 APPLIED 仍被当作普通实例处理
     *
     * @param instanceId 流程实例ID
     * @return true=删除流程实例
     */
    boolean isDeleteFlow(Long instanceId);

    /**
     * 删除流程审批通过：兜底校验该数据无其他在途实例（RUNNING/REJECTED，不含 DRAFT，排除当前实例）后，
     * 删除业务行并把申请置 APPLIED；附件在事务提交后全量清理。由流程引擎在 APPROVED 分支优先调用，
     * 命中删除渠道时跳过 {@link #applyInstanceFormData}。
     *
     * @param instanceId 流程实例ID
     * @return true=命中删除渠道并已执行；false=非删除流程（幂等，按普通流程继续）
     * @throws com.openloom.common.exception.NotAllowedException 该数据仍存在其他在途实例（兜底拒绝，回滚审批）
     */
    boolean applyDeleteFlow(Long instanceId);

    /**
     * 删除流程时丢弃实例的未生效数据：发起草稿行与编辑暂存行一律物理删除（留档对已删除的流程无意义，
     * 且暂存表唯一索引不含删除标记，残留行会阻塞同一实例重提交）
     *
     * @param instanceId 流程实例ID
     */
    void discardInstanceFormData(Long instanceId);

    /**
     * 删除业务数据行（流程退回态删除专用内部通道：不校验业务删除权限位、不新增对外接口）：
     * 子表现行行按主数据全量删除（有 deleted 列逻辑删除、无则物理删除），主行同口径，
     * 同步删除业务流程关联记录；不写业务变更日志、不回收单据号、不处理附件（由流程删除统一清理）
     *
     * @param modelId 数据模型ID
     * @param dataId  业务数据ID（行不存在时静默跳过）
     */
    void deleteDataRow(Long modelId, Long dataId);

    /**
     * 删除流程时的未生效数据渠道
     */
    enum CancelChannel {
        /** 发起草稿（业务行尚未建立） */
        DRAFT,
        /** 删除流程申请（业务行保持原值，放弃本次删除） */
        DELETE,
        /** 编辑流程暂存（业务行保持旧值） */
        EDIT,
        /** 新增数据已入库（删除业务行） */
        CREATED
    }

    /**
     * 新增业务数据（单据号自动生成；必须携带 startFlow 同事务落流程关联记录并发起流程）
     * 数据修改只能通过流程通道：流程任务办理，或对已有数据发起编辑流程（{@link #editSubmit}，需业务 flowEdit 权限位）；
     * 平台不存在无流程直接新增/编辑入口，需要「直接生效」的场景配置无审批工作流
     *
     * @param dto 业务数据内容（modelId + data + startFlow）
     * @return 保存结果（数据ID/单据号/流程关联记录ID/流程实例ID）
     */
    BizDataSaveResult save(BizDataSaveDTO dto);

    /**
     * 保存发起草稿（新增场景的「保存」）：不写业务主表，只创建 DRAFT 实例 + 开始节点待办，
     * 并把载荷写入未生效数据表（见 {@link com.openloom.core.domain.flow.SysBizFlowDraftEntity}）。
     * <p>幂等：sourceDraftId 命中已有草稿时直接返回既有实例与任务。字段权限按开始节点配置校验可写性，
     * 不做必填校验（必填在提交时统一拦截）；不执行提交前/保存后脚本。</p>
     *
     * @param dto 草稿参数（businessId/workflowId/data/sourceDraftId/removedFileIds）
     * @return 保存结果（id=预留业务数据ID、instanceId、taskId；无实例时为 null）
     */
    BizDataSaveResult saveDraft(BizDataSaveDraftDTO dto);

    /**
     * 提交草稿时兑现未生效数据（由流程引擎 submit 的 DRAFT 分支在同一事务内调用）：
     * <ul>
     *   <li>业务未开启「审批通过后入库」：以预留 dataId 立即写入业务主表与子表（单号/审计/脚本同新增口径），
     *       落流程关联记录并删除未生效数据行；</li>
     *   <li>业务开启「审批通过后入库」：提交时取单号，未生效数据置 PENDING（不建业务行），落流程关联记录，
     *       审批通过时由 {@link #applyInstanceFormData} 建行。</li>
     * </ul>
     * 必填与字段权限已由调用方（saveFormData）校验；任一写入失败抛出异常，整体回滚。
     *
     * @param instanceId 草稿实例ID（实例状态仍为 DRAFT）
     */
    void commitDraftData(Long instanceId);

    /**
     * 流程编辑提交（对已有数据发起编辑流程，由 flowEdit 权限位放行）：审批通过后生效——
     * 提交只按预生成实例ID创建暂存行（业务行零写入；data=业务行merge载荷的展示形态、intents=本次意图键），
     * 再落流程关联记录并按同一实例ID发起流程；实例到达 APPROVED 时由流程引擎把暂存载荷写回业务行
     * （见 {@link #applyInstanceFormData}），拒绝/作废/强制结束/异常终止一律不生效。
     * <p>提交时以只读口径解析生效期 CAS 基准 baseVersion（与 {@link #updateDataRow} 的
     * 不相交自动合并判定同源，但无写副作用）；活跃实例互斥口径与直改一致。</p>
     *
     * @param dto 提交流（modelId/dataId/workflowId/data/version）
     * @return 保存结果（数据ID/流程关联记录ID/流程实例ID）
     * @throws com.openloom.common.exception.NotAllowedException       数据行存在活跃流程实例（办理中/已退回待重提交）时抛出
     * @throws com.openloom.common.exception.FieldPermException        提交载荷含开始节点只读字段（越权）
     * @throws com.openloom.common.exception.ConcurrentModifyException 模型存在版本列且与他人改动撞了同一字段
     * @throws com.openloom.common.exception.UpdateException           数据行不存在或已删除
     */
    BizDataSaveResult editSubmit(BizDataEditSubmitDTO dto);

    /**
     * 流程删除提交（对已有数据发起删除流程，由 delete 权限位放行）：提交只按预生成实例ID创建删除申请行
     * （业务行零变更），再落流程关联记录并按同一实例ID发起流程；实例到达 APPROVED 时由流程引擎
     * 兜底校验后删除业务行（见 {@link #applyDeleteFlow}），拒绝/作废/强制结束/异常终止一律不删数据。
     * <p>发起时要求该数据无 RUNNING/REJECTED 在途实例（草稿不阻塞），与编辑流程互斥口径一致。</p>
     *
     * @param dto 提交流（modelId/dataId/workflowId/title/reason/nextAssignees）
     * @return 保存结果（数据ID/流程关联记录ID/流程实例ID）
     * @throws com.openloom.common.exception.NotAllowedException 数据行存在活跃流程实例（办理中/已退回待重提交）时抛出
     * @throws com.openloom.common.exception.UpdateException      数据行不存在或已删除
     */
    BizDataSaveResult deleteSubmit(BizDataDeleteSubmitDTO dto);

    /**
     * 查询指定字段库内去重值（distinct 非空值，供业务列表查询下拉选项）
     * 自动追加逻辑删除与租户/公司隔离过滤；返回值上限 500 条
     *
     * @param modelId 数据模型ID
     * @param field   字段列名（经模型字段+内置列白名单校验）
     * @return 去重去空后的字符串值列表
     */
    List<String> searchOptions(Long modelId, String field);

    /**
     * 查询数据模型所属业务ID（动态权限码校验用）
     *
     * @param modelId 数据模型ID
     * @return 业务ID
     */
    Long getBusinessIdByModel(Long modelId);

    /**
     * 发起表单：绑工作流→解析已发布流程开始节点的视图（source=view，按设备取PC/移动视图）；
     * 未绑或定义不可解析→按业务主表模型字段自动生成（source=auto）
     *
     * @param businessId 业务ID
     * @param workflowId 工作流ID，可为空
     * @param dataId     数据ID（流程编辑场景非空：返回现有数据行与乐观锁基线版本；新增场景传 null）
     * @param device     设备（mobile/pc，可为空按PC处理；移动端优先开始节点移动视图，为空回落PC视图）
     * @return 发起表单定义（source/视图信息/主表模型字段列表；流程编辑场景含 data/dataVersion）
     * @throws com.openloom.common.exception.BusinessException 数据ID非空但数据行不存在时抛出（404）；开始节点未配置视图时抛出
     */
    BizStartFormDTO getStartForm(Long businessId, Long workflowId, Long dataId, String device);

    /**
     * 查询业务的主表模型ID（子流程触发等系统链路按业务定位主表模型）
     *
     * @param businessId 业务ID
     * @return 主表模型ID；业务无主表模型时返回 null
     */
    Long mainModelIdOf(Long businessId);

    /**
     * 系统代创建子流程业务数据（子流程数据独立）：单据号/审计/版本/租户列按系统口径写入，
     * 不跑业务脚本、不走字段权限；仅按输入映射从父数据取值落库主表列与子表行（子表行按序只填映射列）
     *
     * @param dto 创建参数（子模型/工作流/标题/发起人/父侧定位/输入映射）
     * @return 保存结果（数据ID/单据号/流程关联记录ID）；失败抛出异常，由触发链路回退上游
     */
    BizDataSaveResult createChildData(BizChildDataCreateDTO dto);

    /**
     * 批量拆分：把来源数据的子表明细行逐行拆为目标模型的主数据（来源流程审批通过后的系统代创建）。
     * <p>逐行按字段映射（目标主表列名→来源子表列名）取值落目标主表，单据号/审计/版本/租户列按系统口径写入，
     * 不跑业务脚本、不走字段权限；每行同事务落流程关联记录（instanceId=来源实例、state=来源实例终态值），
     * 供列表流程状态回填与来源溯源。同一实例对同一目标模型重复触发时按关联记录判定幂等跳过。</p>
     * <p>调用方须在事务之外持有 {@code LockKey.BIZ_DATA_EDIT + targetModelId} 分布式锁，保证锁覆盖事务提交
     * 且同目标模型的并发拆分串行执行（实现方法本身不加锁）。</p>
     *
     * @param rule       拆分规则（来源模型/来源子表code/目标模型/字段映射JSON）
     * @param srcDataId  来源业务数据ID（申请单主数据）
     * @param instanceId 来源流程实例ID（关联记录回填与幂等判定用）
     * @return 新建目标数据ID列表；已拆分过或来源子表无行时返回空列表
     * @throws com.openloom.common.exception.ArgumentException 规则指向的模型/子表/映射列不合法时抛出
     */
    List<Long> splitBatchData(SysBizBatchRuleEntity rule, Long srcDataId, Long instanceId);

    /**
     * 子流程数据输入重同步（父再次推进到子流程节点：按输入映射覆盖既有子数据的映射列，
     * 子表行以父行数为准增/减）；目标数据版本冲突时抛出（仅目标模型存在版本列），由触发链路翻译为触发失败回退
     *
     * @param dto 同步参数（目标=子数据 / 源=父数据 / 映射=inputMapping）
     */
    void resyncChildData(BizChildDataSyncDTO dto);

    /**
     * 子流程输出回写父数据（完成时点按输出映射把子数据值写回父数据映射列，
     * 父表行以子行数为准增/减）；版本冲突自动重试，仍冲突告警不阻断流程推进（无版本列模型不冲突、单轮即终）
     *
     * @param dto 同步参数（目标=父数据 / 源=子数据 / 映射=outputMapping）
     */
    void writeBackData(BizChildDataSyncDTO dto);

    /**
     * 回填业务数据-流程关联记录的实例ID（子实例启动后调用）
     *
     * @param relId      流程关联记录ID（可为空，空操作）
     * @param instanceId 流程实例ID（可为空，空操作）
     */
    void bindFlowRelInstance(Long relId, Long instanceId);
}
