package com.openloom.core.service.bizCalc;

import com.openloom.core.domain.bizCalc.BizCalcFieldDef;
import com.openloom.core.domain.bizCalc.BizCalcPreviewQuery;
import com.openloom.core.domain.bizCalc.BizCalcRecalcQuery;
import com.openloom.core.domain.bizCalc.BizCalcRunResult;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizQuery.BizCalcMonitorItemDTO;
import com.openloom.core.domain.bizQuery.BizQueryMonitorQuery;

import java.util.List;
import java.util.Map;

/**
 * 业务数据字段计算服务：配置校验、依赖排序、四种执行器（公式/关联/外部/脚本）、
 * 写路径强制重算、试算与单条重算、读时计算（C3）与留痕。
 *
 * <p>边界：只处理「取数」与「计算值物化」，不改变字段权限、流程与导出语义；
 * 计算字段恒只读，人工提交的值一律被重算结果覆盖（KEEP 失败策略下保留库内旧值）。</p>
 */
public interface IBizCalcService {
    /**
     * 解析模型的启用计算字段（按依赖排序；有环时抛业务异常）
     *
     * @param modelId 数据模型ID
     * @return 计算字段定义（无计算字段时为空列表）
     */
    List<BizCalcFieldDef> calcFields(Long modelId);

    /**
     * 保存期校验字段计算配置（配置完整、表达式安全、引用存在、无依赖环、非阅读时字段被用于过滤排序等）
     *
     * @param modelId 数据模型ID
     * @param field   待保存的字段行（已含 calcType/calcConfig/calcEnabled/calcStorage）
     */
    void validateFieldConfig(Long modelId, SysBizDataModelFieldEntity field);

    /**
     * 写路径强制重算：就地覆盖 data 中物化计算字段的值，失败按字段策略阻断或保留旧值
     *
     * @param modelId      数据模型ID
     * @param recordId     业务数据行ID（新增态为空）
     * @param stage        触发阶段（SUBMIT/TASK_SAVE/APPLY/IMPORT/RECALC）
     * @param data         待落库数据（就地修改）
     * @param trialToken   试算令牌（空=不做差异确认）
     * @param confirmToken 差异确认令牌（空=未确认；非空时按最终值落库，最多确认一次）
     * @return 本次成功算出的字段值（key=字段键；调用方按物理列类型转换后落库）
     */
    Map<String, Object> applyOnWrite(Long modelId, Long recordId, String stage, Map<String, Object> data,
                                     String trialToken, String confirmToken);

    /**
     * 读时计算：就地补齐 C3 字段展示值（不落库；外部来源失败按字段策略降级）
     *
     * @param modelId 数据模型ID
     * @param rows    数据行（就地修改）
     */
    void applyReadTime(Long modelId, List<Map<String, Object>> rows);

    /**
     * 试算：按表单当前值计算指定计算字段（只读、不落库，签发试算令牌）
     *
     * @param query 试算请求
     * @return 计算结果与试算令牌
     */
    BizCalcRunResult preview(BizCalcPreviewQuery query);

    /**
     * 单条重算：只重算允许重算的物化字段并写库留痕（不重算未列出的字段）
     *
     * @param query 重算请求
     * @return 重算结果
     */
    BizCalcRunResult recalc(BizCalcRecalcQuery query);

    /**
     * 计算监控统计：按（模型/字段/阶段）聚合留痕，返回调用量、失败次数与耗时
     *
     * @param query 监控统计条件（空时间窗默认最近 24 小时）
     * @return 聚合明细
     */
    List<BizCalcMonitorItemDTO> traceSummary(BizQueryMonitorQuery query);
}
