package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 业务数据分页查询
 */
@Data
public class BizDataPageQuery {
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
    private List<BizDataFilter> filters;
    private List<BizDataOrder> orders;
    /**
     * 查询方案ID（为空时固定走模型直查，与存量行为完全一致）
     */
    private Long planId;
    /**
     * 查询参数值（键为方案参数名；为空时按方案参数默认值）
     */
    private Map<String, Object> params;
    /**
     * 平台注入条件（关联列表/外部视图使用，非前端可自由指定）：MODEL 方式与 filters 合并后交给服务端过滤，
     * SCRIPT/HOOK 方式在结果回来后由平台逐行校验并丢弃不匹配行（脚本无法绕过）。
     */
    private List<BizDataFilter> injectedFilters;
}
