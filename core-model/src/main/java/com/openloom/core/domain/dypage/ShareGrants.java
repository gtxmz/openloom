package com.openloom.core.domain.dypage;

import lombok.Data;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 分享页数据访问声明集：从动态页面schema中静态解析出的业务/模型/字典ID集合，
 * 匿名分享访问时仅声明集内的数据接口可用（声明集之外一律拒绝），防止拿分享页ID探测其他数据
 */
@Data
public class ShareGrants {
    /**
     * 声明引用的业务ID集合：组件props.businessId，以及由模型行反向带出的所属业务ID
     */
    private Set<Long> businessIds = new LinkedHashSet<>();
    /**
     * 声明引用的数据模型ID集合：组件props.modelId、由业务展开的主模型，以及递归展开的子模型
     */
    private Set<Long> modelIds = new LinkedHashSet<>();
    /**
     * 声明引用的字典ID集合：组件props.dictId，以及模型字段元数据（CODE字段）中引用的字典
     */
    private Set<Long> dictIds = new LinkedHashSet<>();
}
