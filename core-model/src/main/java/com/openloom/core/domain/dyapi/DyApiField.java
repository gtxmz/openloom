package com.openloom.core.domain.dyapi;

import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import lombok.Data;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;

/**
 * 动态接口响应字段描述（表绑定/手写SQL 接口的响应数据结构，供动态页面设计器组件自动绑定使用）
 */
@Data
public class DyApiField {
    /**
     * 字段名（响应数据行中的键；表绑定与手写SQL 均为数据库列名/查询别名的原名）
     */
    private String name;
    /**
     * 数据库物理类型名（如 varchar/bigint/timestamp，来自列元数据或查询结果集元数据）
     */
    private String type;
    /**
     * 平台语义列类型（物理类型经 {@link com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper} 映射产出），
     * 映射不出时为 null
     */
    private DynamicColumnKind kind;
    /**
     * 字段说明（表绑定=列注释；手写SQL 结果集元数据取不到注释时为空）
     */
    private String comment;
    /**
     * 写入是否由系统自动维护（id/deleted/审计列；表结构级标记，与接口配置无关）
     * <p>新增/修改配置时此类列不可勾选（清单自动剔除，id 保留为强制包含），查询返回列不受限；
     * 租户列按接口配置的 tenantColumn 判定，不在此标记内；手写SQL 类与列元数据不可得时为 null</p>
     */
    private Boolean managed;
}
