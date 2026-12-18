package com.openloom.core.domain.dict;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompTreeEntity;
import com.openloom.core.domain.dict.proxy.SysDictItemEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dict_item", comment = "数据字典明细")
@TableIndex(name = "comp_dict", fields = {"compId"}, comment = "按公司/租户检索字典明细")
@TableIndex(name = "idx_dict_item_dict", fields = {"dictId"}, comment = "按字典检索明细项的主查询路径")
@EasyAlias("di")
@EntityFileProxy
public class SysDictItemEntity extends CompTreeEntity implements ProxyEntityAvailable<SysDictItemEntity , SysDictItemEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, comment = "字典ID")
    private Long dictId;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 30, comment = "真实值")
    private String value;
}
