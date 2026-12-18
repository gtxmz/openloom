package com.openloom.core.domain.dyapi;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import static com.easy.query.core.annotation.EasyWhereCondition.Condition.*;

@EqualsAndHashCode(callSuper = true)
@Data
public class DyApiQuery extends SortPageInfo {
    @EasyWhereCondition(type = LIKE)
    private String path;
    @EasyWhereCondition(type = LIKE)
    private String name;
    @EasyWhereCondition(type = EQUAL)
    private Boolean enable;
    @EasyWhereCondition(type = LIKE)
    private String methods;
    @EasyWhereCondition(type = LIKE)
    private String perms;
    /**
     * 接口类型（SCRIPT=Java脚本；TABLE=表绑定；SQL=手写SQL）
     */
    @EasyWhereCondition(type = EQUAL)
    private DyApiTypeEnum apiType;
    /**
     * 接口来源（默认只看动态接口；MCP 内建接口在 MCP 服务内维护）
     */
    @EasyWhereCondition(type = EQUAL)
    private DyApiOriginEnum origin = DyApiOriginEnum.HTTP;
}
