package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

/**
 * 业务数据导出方案摘要查询（业务列表导出设置弹窗使用）。
 * <p>只返回请求中列出的方案：业务列表组件绑定哪些导出方案由配置决定，不按模型列出全部导出方案。</p>
 */
@Data
public class BizDataExportPlanQuery {
    /**
     * 数据模型ID（方案归属模型必须与其一致）
     */
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    /**
     * 导出方案ID清单（组件属性面板绑定的导出方案）
     */
    @NotEmpty(message = "导出方案ID不能为空")
    private List<Long> planIds;
}
