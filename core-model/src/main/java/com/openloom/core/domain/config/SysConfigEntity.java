package com.openloom.core.domain.config;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.config.proxy.SysConfigEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.util.List;

/**
 * 系统配置表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_config", comment = "系统配置表")
@TableIndex(name = "idx_config_key", fields = {"key"}, comment = "按参数键名读取配置的主查询路径")
@EasyAlias("config")
@EntityFileProxy
public class SysConfigEntity extends Entity implements ProxyEntityAvailable<SysConfigEntity , SysConfigEntityProxy> {
    /**
     * 参数键名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "参数键名")
    private String key;
    /**
     * 参数键值
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "参数键值")
    private String value;
    /**
     * 参数名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "参数名称")
    private String name;
    /**
     * 参数分组（为空表示未分组）
     */
    @Column("cfg_group")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, name = "cfg_group", comment = "参数分组")
    private String group;
    /**
     * 参数对应的前端的控件类型
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "参数对应的前端的控件类型")
    private ConfigControlType controlType;
    /**
     * 数字控件每次加减的量,当控件类型为number时需要设置
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "数字控件每次加减的量,当控件类型为number时需要设置")
    private Short numberStep;
    /**
     * 数字控件的值的精度(小数位数),不能小于step的小数位数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "数字控件的值的精度(小数位数),不能小于step的小数位数")
    private Short numberPrecision;
    /**
     * 数字控件的最小值
     */
    @TableColumn(kind = DynamicColumnKind.DECIMAL, comment = "数字控件的最小值")
    private BigDecimal numberMin;
    /**
     * 数字控件的最大值
     */
    @TableColumn(kind = DynamicColumnKind.DECIMAL, comment = "数字控件的最大值")
    private BigDecimal numberMax;
    /**
     * 选择框的选项,格式[{"label":"x","value":"x"},{"label":"xx","value":"xx"}]
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000,
            comment = "选择框的选项,格式[{\"label\":\"x\",\"value\":\"x\"},{\"label\":\"xx\",\"value\":\"xx\"}]")
    private List<ConfigSelectOption> selectOptions;
    /**
     * 参数是否必填
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "参数是否必填")
    private Boolean required;
    /**
     * 是否内置参数（内置参数不能被删除）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否内置参数（内置参数不能被删除）")
    private Boolean buildIn;
    /**
     * 备注
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "备注")
    private String remark;
    /**
     * 校验规则（SnEL表达式）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000, comment = "校验规则（SnEL表达式）")
    private String validate;
    /**
     * 排序
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序")
    private Integer sort;
}
