package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 业务数据选择器查询（R4）：按选择器方案做关键字远程搜索、全量取数或逐级取数。
 * <p>关键字分页加载时空关键字直接返回空集合——避免选择器被当作全量列表通道；
 * 全量与逐级加载不依赖关键字，空关键字照常取数。</p>
 */
@Data
public class BizDataLookupQuery {
    /**
     * 数据模型ID（方案已绑定模型，前端未快照到模型时可省略，由方案归属模型解析）
     */
    private Long modelId;
    /**
     * 查询方案ID（必须为 LOOKUP 场景方案）
     */
    @NotNull(message = "查询方案ID不能为空")
    private Long planId;
    /**
     * 搜索关键字（分页加载下空串返回空集合；全量与逐级加载可空）
     */
    private String keyword;
    /**
     * 父节点取值（逐级加载：空表示取根层；分页与全量加载忽略）
     */
    private String parentValue;
    /**
     * 页码（从1开始）
     */
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    /**
     * 每页行数（上限 100）
     */
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
}
