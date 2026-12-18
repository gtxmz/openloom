package com.openloom.core.service.impl.bizData;

import com.easy.query.core.api.client.EasyQueryClient;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.basic.api.flat.MapQueryable;
import com.easy.query.core.basic.jdbc.executor.internal.enumerable.JdbcStreamResult;
import com.easy.query.core.common.MapValue;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.*;
import com.openloom.common.utils.*;
import com.openloom.core.domain.bizData.*;
import com.openloom.core.domain.bizData.proxy.SysBizDataTemplateEntityProxy;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.flow.*;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.*;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.file.IFileCleanupService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.bizDesign.ContentSanitizer;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;
import tools.jackson.core.type.TypeReference;

import java.sql.Clob;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.FIELD_KEY_PATTERN;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import static com.openloom.core.service.impl.schema.DynamicTableFacade.columnName;
import com.openloom.core.service.impl.auth.AuthSupport;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import static com.openloom.core.service.impl.bizData.BizDataSchemaSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataFilterSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataRowSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataTypes.*;

/**
 * {@code BizDataService} 拆分协作类：BillSupport 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataBillSupport {

    /**
     * 单据号取号最大尝试次数（CAS 冲突或并发建行撞唯一键时按次数重试）
     */
    private static final int BILL_NO_MAX_ATTEMPTS = 3;

    @Inject
    private IBizCalcService bizCalcService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private EasyEntityQuery db;

    /**
         * 写路径强制重算（新增/更新/暂存/回存共用）：计算字段恒以服务端结果为准并覆盖提交值，
         * 差异确认（611）在此抛出且早于任何写库动作。
         *
         * @param modelId       数据模型ID
         * @param recordId      业务数据行ID（新增态为空）
         * @param stage         触发阶段（SUBMIT/TASK_SAVE/APPLY）
         * @param data          待落库数据（就地覆盖计算字段值）
         * @param fieldByColumn 主表字段白名单
         * @param database      目标数据源方言
         */
    void applyCalcOnWrite(Long modelId, Long recordId, String stage, Map<String, Object> data,
                                  Map<String, SysBizDataModelFieldEntity> fieldByColumn, DynamicDatabase database) {

        applyCalcOnWrite(modelId, recordId, stage, data, fieldByColumn, database,
                BizDataBillSupport.calcToken(CALC_TRIAL_HEADER), BizDataBillSupport.calcToken(CALC_CONFIRM_HEADER));
    
    }

    /**
         * 写路径强制重算（显式令牌口径）：系统代创建（批量拆分/映射搬运）传空令牌，不做试算差异确认
         *
         * @param modelId       数据模型ID
         * @param recordId      业务数据行ID
         * @param stage         触发阶段
         * @param data          待落库数据（就地覆盖计算字段值）
         * @param fieldByColumn 主表字段白名单
         * @param database      目标数据源方言
         * @param trialToken    试算令牌（空=不比对）
         * @param confirmToken  差异确认令牌（空=未确认）
         */
    void applyCalcOnWrite(Long modelId, Long recordId, String stage, Map<String, Object> data,
                                  Map<String, SysBizDataModelFieldEntity> fieldByColumn, DynamicDatabase database,
                                  String trialToken, String confirmToken) {

        if (data.isEmpty()) {
            return;
        }
        var computed = bizCalcService.applyOnWrite(modelId, recordId, stage, data, trialToken, confirmToken);
        if (computed.isEmpty()) {
            return;
        }
        //计算值按物理列类型转换：与提交值同一归一化口径（日期串/数字串不能原样交给驱动）
        var calcData = new LinkedHashMap<String, Object>();
        var calcFields = new LinkedHashMap<String, SysBizDataModelFieldEntity>();
        for (var entry : computed.entrySet()) {
            var field = fieldByColumn.get(entry.getKey());
            if (field != null) {
                calcData.put(entry.getKey(), entry.getValue());
                calcFields.put(entry.getKey(), field);
            }
        }
        if (calcData.isEmpty()) {
            return;
        }
        BizDataSubTableService.normalizeMainData(calcData, calcFields, database);
        data.putAll(calcData);
    
    }

    /**
         * 读取计算试算/确认请求头（非 web 上下文或未携带时返回 null）
         *
         * @param name 请求头名称
         * @return 请求头值
         */
    static String calcToken(String name) {

        var ctx = ContextUtils.getContext();
        if (ctx == null) {
            return null;
        }
        var value = ctx.header(name);
        return StringUtils.isEmpty(value) ? null : value;
    
    }

    /**
         * 发起工作流时同事务落流程关联记录
         *
         * @param model     数据模型
         * @param startFlow 发起流程参数（工作流ID + 节点标题）
         * @param dataId    业务数据ID
         * @return 关联记录ID
         */
    Long insertFlowRel(SysBizDataModelEntity model, BizDataStartFlow startFlow, Long dataId) {

        var workflow = bizDesignService.getWorkflowById(startFlow.getWorkflowId());
        AssertUtils.isTrue(workflow != null && model.getBusinessId().equals(workflow.getBusinessId()), "工作流不存在或不属于该业务");
        return insertFlowRel(model, workflow.getId(), workflow.getVersion(), dataId, startFlow.getTitle());
    
    }

    /**
         * 落流程关联记录（工作流与版本由调用方给定：草稿提交取实例钉住的版本，不复用工作流当前版本）
         *
         * @param model           数据模型
         * @param workflowId      工作流ID
         * @param workflowVersion 工作流版本
         * @param dataId          业务数据ID
         * @param currentNodeName 当前节点名（新增/发起路径取流程标题，与原口径一致）
         * @return 关联记录ID
         * @throws InsertException 插入未生效时抛出
         */
    Long insertFlowRel(SysBizDataModelEntity model, Long workflowId, Integer workflowVersion, Long dataId,
                               String currentNodeName) {

        var rel = new SysBizFlowRelEntity();
        rel.setBusinessId(model.getBusinessId());
        rel.setModelId(model.getId());
        rel.setDataId(dataId);
        rel.setWorkflowId(workflowId);
        rel.setWorkflowVersion(workflowVersion);
        rel.setState("RUNNING");
        rel.setCurrentNodeName(currentNodeName);
        if (db.insertable(rel).executeRows() == 0) {
            throw new InsertException();
        }
        return rel.getId();
    
    }

    String generateBillNo(SysBusinessDTO business) {

        return generateBillNos(business, 1).getFirst();
    }

    /**
     * 批量取号：一次读取计数器并 CAS 预留整段流水（current+1 … current+count），
     * 批量拆分等成批建行不再逐行一读一写；段内任一号超出位宽在写库前报错，计数器不推进
     *
     * @param business 业务（单据号规则来源，可为 null 走 4 位流水兜底）
     * @param count    本次取号个数
     * @return 按序生成的单据号
     */
    List<String> generateBillNos(SysBusinessDTO business, int count) {

        if (count <= 0) {
            return List.of();
        }
        var prefix = new StringBuilder();
        var tail = new StringBuilder();
        var dateValues = new ArrayList<String>();
        Integer serialLength = null;
        if (business != null && business.getBillNoRule() != null) {
            for (var rule : business.getBillNoRule()) {
                if (rule == null || rule.getType() == null) {
                    continue;
                }
                switch (rule.getType()) {
                    case "text" ->
                            (serialLength == null ? prefix : tail).append(rule.getContent() == null ? "" : rule.getContent());
                    case "date" -> {
                        var dateValue = BizDataBillSupport.formatDateSegment(rule.getFormat(), "单据号规则");
                        (serialLength == null ? prefix : tail).append(dateValue);
                        dateValues.add(dateValue);
                    }
                    case "serial" -> {
                        if (serialLength == null) {
                            serialLength = rule.getLength() == null ? 4 : Math.clamp(rule.getLength(), 1, 18);
                        }
                    }
                    default -> throw new ArgumentException("单据号规则类型不合法[" + rule.getType() + "]");
                }
            }
        }
        if (serialLength == null) {//未配置 serial 段时按4位流水兜底，保证单号不重复
            serialLength = 4;
        }
        var seqKey = BizDataBillSupport.billNoSeqKey(business == null ? null : business.getId(), dateValues);
        //并发取号：读取-预留-CAS 冲突（或被其它线程抢先建行）时重试，避免热点计数器下直接失败
        for (int attempt = 1; ; attempt++) {
            var seqRow = db.queryable(SysBizBillNoSeqEntity.class).where(p -> p.seqKey().eq(seqKey)).firstOrNull();
            long current = seqRow == null || seqRow.getCurrentValue() == null ? 0L : seqRow.getCurrentValue();
            //先格式化全部单号再落库：流水用尽在写入前显式报错，计数器停在上限不推进（重复尝试幂等报错）
            var billNos = new ArrayList<String>(count);
            for (int i = 1; i <= count; i++) {
                billNos.add(prefix + BizDataBillSupport.formatBillNoSerial(current + i, serialLength) + tail);
            }
            long next = current + count;
            try {
                if (seqRow == null) {
                    var seq = new SysBizBillNoSeqEntity();
                    seq.setSeqKey(seqKey);
                    seq.setCurrentValue(next);
                    if (db.insertable(seq).executeRows() == 0) {
                        throw new InsertException();
                    }
                    return billNos;
                }
                //CAS：仅当当前值仍是读取时的值才推进整段，兜底并发取号不静默重号
                var updated = db.updatable(SysBizBillNoSeqEntity.class)
                        .setColumns(p -> p.currentValue().set(next))
                        .where(p -> p.id().eq(seqRow.getId()))
                        .where(p -> p.currentValue().eq(seqRow.getCurrentValue()))
                        .executeRows();
                if (updated > 0) {
                    return billNos;
                }
            } catch (RuntimeException e) {
                //并发建行撞唯一键等写入异常按取号冲突处理；重试耗尽保留原始异常后抛出
                if (attempt >= BILL_NO_MAX_ATTEMPTS) {
                    if (e instanceof InsertException || e instanceof ConcurrentModifyException) {
                        throw e;
                    }
                    var wrapped = new ConcurrentModifyException("单据号取号冲突，请重试");
                    wrapped.addSuppressed(e);
                    throw wrapped;
                }
            }
            if (attempt >= BILL_NO_MAX_ATTEMPTS) {
                throw new ConcurrentModifyException("单据号取号冲突，请重试");
            }
            try {
                Thread.sleep(5L * attempt);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ConcurrentModifyException("单据号取号冲突，请重试");
            }
        }
    
    }

    /**
         * 单据号流水计数器表行键（sys_biz_bill_no_seq.seq_key，唯一索引 uk_biz_bill_no_seq_key）：
         * 业务ID + 各日期段渲染值（按出现顺序）。
         * <p>键不拼公司ID，计数器跨公司共享（单号在同一物理表内跨公司唯一）；
         * 日期渲染值随周期滚动自动换键，天然实现每月/每日/每年从 1 起；text 段不进键，改前缀文本时序号延续不重号。</p>
         *
         * @param businessId 业务ID，可为 null（按 0 处理）
         * @param dateValues 单据号规则中日期段的当前渲染值（按出现顺序）
         * @return 表行键
         */
    static String billNoSeqKey(Long businessId, List<String> dateValues) {

        var key = new StringBuilder().append(businessId == null ? 0 : businessId);
        for (var dateValue : dateValues) {
            key.append('_').append(dateValue);
        }
        return key.toString();
    
    }

    /**
         * 流水值递增：行不存在（currentValue=null）从 1 起，否则当前值 +1
         *
         * @param currentValue 表中已发出的最大流水值，可为 null（无该键行）
         * @return 本次取号的流水值
         */
    static long nextBillNoSeq(Long currentValue) {

        return currentValue == null ? 1 : currentValue + 1;
    
    }

    /**
         * 流水号补零格式化：位宽不足左补零，超出位宽（流水用尽）显式报错不静默变长
         *
         * @param seq          流水号
         * @param serialLength 流水位宽
         * @return 补零后的流水字符串
         */
    static String formatBillNoSerial(long seq, int serialLength) {

        var serial = Long.toString(seq);
        if (serial.length() > serialLength) {
            throw new ArgumentException("单据号流水已达上限[" + serialLength + "位]，请调整单据号规则");
        }
        return "0".repeat(serialLength - serial.length()) + serial;
    
    }

    /**
         * 格式化当前日期为规则日期段
         *
         * @param format    日期格式，为空则用 yyyyMMdd
         * @param ruleLabel 规则名称（错误提示用）
         * @return 格式化后的日期字符串
         */
    static String formatDateSegment(String format, String ruleLabel) {

        var pattern = StringUtils.isNotEmpty(format) ? format : "yyyyMMdd";
        try {
            return LocalDate.now().format(DateTimeFormatter.ofPattern(pattern));
        } catch (IllegalArgumentException e) {
            throw new ArgumentException(ruleLabel + "日期格式不合法[" + pattern + "]");
        }
    
    }
}
