package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelFieldEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_data_model_field", comment = "业务数据模型字段表")
@TableIndex(name = "idx_biz_field_model", fields = {"modelId"}, comment = "按模型检索字段清单")
@TableIndex(name = "idx_bdmf_model_field", fields = {"modelId", "fieldKey"}, comment = "同模型字段清单与唯一校验主路径")
@TableIndex(name = "idx_bdmf_ref_model", fields = {"refModelId"}, comment = "字段引用反查")
@EasyAlias("bizDataModelField")
@EntityFileProxy
@FieldNameConstants
public class SysBizDataModelFieldEntity extends Entity implements ProxyEntityAvailable<SysBizDataModelFieldEntity, SysBizDataModelFieldEntityProxy> {
    /**
     * 所属数据模型ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属数据模型ID")
    private Long modelId;
    /**
     * 字段名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "字段名称")
    private String name;
    /**
     * 数据库字段名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "数据库字段名")
    private String fieldKey;
    /**
     * 字段类型
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "字段类型")
    private String type;
    /**
     * 长度（TEXT最大长度 / DECIMAL总长度=整数部分+小数部分的位数）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "长度（TEXT最大长度 / DECIMAL总长度=整数部分+小数部分的位数）")
    private Integer length;
    /**
     * 小数位数（type=DECIMAL时使用，不能超过length）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "小数位数（type=DECIMAL时使用，不能超过length）")
    private Integer scale;
    /**
     * 是否必填
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否必填")
    private Boolean required;
    /**
     * 排序号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序号")
    private Integer sort;
    /**
     * 默认值
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "默认值")
    private String defaultValue;
    /**
     * 描述
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "描述")
    private String description;
    /**
     * 数据字典ID（type=CODE时使用）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据字典ID（type=CODE时使用）")
    private Long dictId;
    /**
     * 数据模型来源（type=OBJECT时使用）：main当前业务主表 other_module其他模块
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "数据模型来源（type=OBJECT时使用）：main当前业务主表 other_module其他模块")
    private String objectSource;
    /**
     * 引用模块ID（OBJECT + other_module）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "引用模块ID（OBJECT + other_module）")
    private Long refModuleId;
    /**
     * 引用业务ID（OBJECT + other_module）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "引用业务ID（OBJECT + other_module）")
    private Long refBusinessId;
    /**
     * 引用数据模型ID（OBJECT + other_module）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "引用数据模型ID（OBJECT + other_module）")
    private Long refModelId;
    /**
     * 是否系统内置字段（不可删除）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否系统内置字段（不可删除）")
    private Boolean builtIn;
    /**
     * 是否派生字段（值由前端联动脚本按其他字段算出，如金额=数量×单价）。
     * 派生字段豁免流程节点的字段权限越权校验：只读的派生字段仍允许随联动结果落库，
     * 变更日志里标注为系统派生。
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否派生字段（值由前端联动脚本按其他字段算出，如金额=数量×单价）")
    private Boolean derived;
    /**
     * 是否隐藏：仅视图设计器/工作流编辑器/自动表单等设计态配置界面不再展示该字段，
     * 物理列照常参与建表与同步，已有引用与运行态历史数据不受影响
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否隐藏：仅设计态配置界面不可见，物理列与运行态照常")
    private Boolean hidden;
    /**
     * 内容类型标记（取值见 ContentKind）：视图保存/发布时扫描组件字段绑定自动反推，设计者无需感知。
     * 单调置位（一旦标记不再取消）；写入端按标记决定净化口径：HTML 白名单净化、NONE/MARKDOWN/未标记恒等放行
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "内容类型标记（发布时自动反推，单调置位）：NONE/HTML/MARKDOWN")
    private String contentKind;

    /**
     * 加密方式（取值见 EncryptType）：NONE 不加密 / AES 标准 AES 密文（禁用全部搜索条件与排序）
     * / TOKEN 字符级 token 密文（支持任意长度模糊搜索，禁排序与范围类查询）。
     * 写入自动加密、读取自动解密，解密失败报错指引人工处理；列长按密文膨胀上界自动扩容。
     * 可随时切换方式，但切换不处理存量数据（平台不提供搬迁）：切换后存量数据读取报错，需人工处理。
     * 升级提醒：旧布尔 encrypted 列已弃用，存量开启行须人工映射为 TOKEN（本列由启动同步补建，不做程序迁移）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "加密方式：NONE/AES/TOKEN（切换不处理存量数据）")
    private String encryptType;
    /**
     * 计算方式：FORMULA 公式 / LOOKUP 关联取值 / EXTERNAL 外部取值 / SCRIPT 脚本；空=普通字段
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "计算方式：FORMULA/LOOKUP/EXTERNAL/SCRIPT；空=普通字段")
    private String calcType;
    /**
     * 计算配置JSON：依赖声明、落库时机、失败策略、精度/空值、是否可重算、试算开关/防抖/超时、规则版本
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "计算配置JSON：依赖声明、落库时机、失败策略、精度/空值、是否可重算、试算开关/防抖/超时、规则版本")
    private String calcConfig;
    /**
     * 是否启用计算
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用计算")
    private Boolean calcEnabled;
    /**
     * 计算存储：MATERIALIZED 物化落库(C2) / READ_TIME 读时展示(C3)
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "计算存储：MATERIALIZED 物化落库(C2) / READ_TIME 读时展示(C3)")
    private String calcStorage;
    /**
     * 外部数据源模型字段对应的外部列名（仅 storage_type=EXTERNAL 的模型使用；空=与 fieldKey 相同）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "外部数据源模型字段对应的外部列名")
    private String extColumn;
}
