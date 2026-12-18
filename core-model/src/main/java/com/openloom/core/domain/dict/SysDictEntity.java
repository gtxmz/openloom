package com.openloom.core.domain.dict;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.domain.dict.proxy.SysDictEntityProxy;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dict", comment = "数据字典")
@TableIndex(name = "comp_dict", fields = {"compId"}, comment = "按公司/租户检索字典")
@TableIndex(name = "idx_dict_comp_code", fields = {"compId", "code"}, comment = "按公司+编码定位字典的主查询路径")
@EasyAlias("dict")
@EntityFileProxy
public class SysDictEntity extends CompEntity implements ProxyEntityAvailable<SysDictEntity , SysDictEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 30, comment = "编码")
    private String code;
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "名称")
    private String name;
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序")
    private Integer sort;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否树形结构")
    private Boolean tree;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, notNull = BoolDefault.TRUE, defaultValue = "'0'",
            comment = "是否系统内置（仅种子导入，默认false）")
    private Boolean system;
    /**
     * 所属插件ID（插件登记的字典；卸载时用于精确检查字典引用）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "所属插件ID")
    private String pluginId;
}
