package com.openloom.core.domain.bizDesign;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 打印模板版本分页查询参数
 *
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class BizPrintTemplateVersionPageQuery extends SortPageInfo {
    /**
     * 打印模板ID
     */
    @NotNull(message = "打印模板ID不能为空")
    private Long templateId;
}
