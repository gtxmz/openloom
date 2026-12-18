package com.openloom.core.domain.res;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompTreeEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.res.proxy.SysResEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_res", comment = "资源表")
@TableIndex(name = "ancestors", fields = {"ancestors"}, comment = "按祖级路径检索资源树")
@TableIndex(name = "res_compid", fields = {"compId"}, comment = "按公司检索资源")
@TableIndex(name = "idx_res_comp_code", fields = {"compId", "code"}, comment = "租户内按编码定位资源")
@EasyAlias("res")
@EntityFileProxy
public class SysResEntity extends CompTreeEntity implements ProxyEntityAvailable<SysResEntity, SysResEntityProxy> {
    /**
     * 资源编码
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "资源编码", notNull = BoolDefault.TRUE)
    private String code;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否全局的（即所有人都有这个资源）", notNull = BoolDefault.TRUE)
    private Boolean global;
}
