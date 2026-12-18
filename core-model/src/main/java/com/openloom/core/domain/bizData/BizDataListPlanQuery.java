package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 运行态列表方案视图查询（业务列表组件加载能力声明与参数定义使用）。
 * <p>方案由组件配置绑定，须归属指定模型：不接受按模型枚举方案，也不接受跨模型读取方案配置。</p>
 */
@Data
public class BizDataListPlanQuery {
    /**
     * 数据模型ID（方案归属模型必须与其一致）
     */
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    /**
     * 列表方案ID（组件属性面板绑定的列表方案）
     */
    @NotNull(message = "列表方案ID不能为空")
    private Long planId;
}
