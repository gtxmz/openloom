package com.openloom.core.domain.bizCalc;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 字段计算配置（序列化到 {@code sys_biz_data_model_field.calc_config}）。
 *
 * <p>按 {@code calcType} 只读取各自分支的配置项，其余字段为空不影响执行；
 * {@code deps}/{@code onFail}/{@code recalcable}/{@code trial*} 为四种方式公共配置。</p>
 */
@Data
public class BizCalcConfig {
    /**
     * 公式表达式（calcType=FORMULA）：变量为字段键，另提供 $user/$userName/$now
     */
    private String expression;
    /**
     * 关联取值：引用数据模型ID（calcType=LOOKUP）
     */
    private Long refModelId;
    /**
     * 关联取值：本模型匹配字段键（以本行该字段值去引用模型匹配）
     */
    private String matchField;
    /**
     * 关联取值：引用模型匹配字段键
     */
    private String refMatchField;
    /**
     * 关联取值：从引用模型行读取的字段键（即本字段取值来源）
     */
    private String valueField;
    /**
     * 外部取值：接口配置ID（sys_api_config，calcType=EXTERNAL）
     */
    private Long apiId;
    /**
     * 外部取值：请求体字段映射（请求键 → 本模型字段键）
     */
    private Map<String, String> requestFields;
    /**
     * 外部取值：响应 JSON 取值路径（点分，如 data.amount；空=直接取响应根）
     */
    private String outputPath;
    /**
     * 脚本取值：查询脚本ID（calcType=SCRIPT，脚本类型必须为 CALC）
     */
    private Long scriptId;
    /**
     * 脚本取值：脚本返回 Map 中作为本字段值的键（空=返回 Map 的唯一键或字段键）
     */
    private String outputField;
    /**
     * 显式依赖字段键（公式变量自动识别之外补充的依赖，如关联/外部/脚本入参）
     */
    private List<String> deps;
    /**
     * 计算失败策略：BLOCK 阻断并回滚 / KEEP 保留旧值并标记失败；空按 BLOCK
     */
    private String onFail;
    /**
     * 是否允许单条重算（false 时不对该字段开放重算入口）
     */
    private Boolean recalcable;
    /**
     * 规则版本（参与幂等摘要；配置变更时由保存侧递增）
     */
    private Integer calcVer;
    /**
     * 结果小数位（空按字段 scale）
     */
    private Integer precision;
    /**
     * 舍入方式（BigDecimal RoundingMode 名称，空按 HALF_UP）
     */
    private String rounding;
    /**
     * 空值处理：ZERO 置零 / NULL 保持空；空按 NULL
     */
    private String emptyPolicy;
    /**
     * 是否开启实时试算（默认不开）
     */
    private Boolean trialEnabled;
    /**
     * 试算防抖毫秒（默认 500，前端使用）
     */
    private Integer trialDebounce;
    /**
     * 试算超时毫秒（默认 3000）
     */
    private Integer trialTimeout;
}
