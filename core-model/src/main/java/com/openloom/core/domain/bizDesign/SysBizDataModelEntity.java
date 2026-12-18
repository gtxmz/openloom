package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_data_model", comment = "业务数据模型表")
@TableIndex(name = "idx_biz_model_business", fields = {"businessId"}, comment = "按业务检索模型清单")
@TableIndex(name = "idx_bdm_code", fields = {"code"}, comment = "按数据库表名定位模型")
@TableIndex(name = "idx_bdm_business_type", fields = {"businessId", "modelType"}, comment = "按业务+模型类型查询模型清单")
@TableIndex(name = "idx_bdm_main_model", fields = {"mainModelId"}, comment = "子表按主表模型ID反查")
@EasyAlias("bizDataModel")
@EntityFileProxy
@FieldNameConstants
public class SysBizDataModelEntity extends Entity implements ProxyEntityAvailable<SysBizDataModelEntity, SysBizDataModelEntityProxy> {
    /**
     * 所属业务ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属业务ID")
    private Long businessId;
    /**
     * 模型名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "模型名称")
    private String name;
    /**
     * 数据库表名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "数据库表名")
    private String code;
    /**
     * 模型类型：main主表 sub子表
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "模型类型：main主表 sub子表")
    private String modelType;
    /**
     * 关联的主表模型ID（子表必填）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "关联的主表模型ID（子表必填）")
    private Long mainModelId;
    /**
     * 主表到子表的关联关系：ONE_TO_ONE / ONE_TO_MANY
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "主表到子表的关联关系：ONE_TO_ONE / ONE_TO_MANY")
    private String relation;
    /**
     * 表类型（多选）：BASE_ENTITY / RESOURCE / VERSION / TREE
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "表类型（多选）：BASE_ENTITY / RESOURCE / VERSION / TREE")
    private List<String> tableTypes;
    /**
     * 索引定义（json），同步到数据库时生效：建表时随表创建，表已存在时只输出比对结果与 SQL 由管理员手工执行
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "索引定义（json），同步到数据库时生效：建表时随表创建，表已存在时只输出比对结果与 SQL 由管理员手工执行")
    private List<ModelIndex> indexes;
    /**
     * 描述
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "描述")
    private String description;
    /**
     * 是否导入自系统平台表（sys_ 前缀）：表结构只读，仅允许「从表结构刷新配置」（数据库→配置），禁止通过配置同步表结构（配置→数据库）
    */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否导入自系统平台表：表结构只读，仅允许从表结构刷新配置，禁止配置反向同步")
    private Boolean sysTable;
    /**
     * 数据来源：table 物理表（默认，空视为 table）/ dbView 数据库视图
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "数据来源：table物理表（默认）/ dbView数据库视图")
    private String sourceType;
    /**
     * 视图配置态定义（json）：非空表示由配置生成维护（viewSql 由后端保存时生成写入），为空表示手写 SQL 维护；模式由此列是否非空推导，不另设标记列
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "视图配置态定义（json）：非空=配置生成维护，为空=手写SQL维护")
    private ViewConfig viewConfig;
    /**
     * 视图权威 SELECT（单条语句）：配置态由后端保存时生成写入，手写态由配置者直接编辑；视图同步与预览的唯一依据
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "视图权威SELECT：配置态保存时生成，手写态直接编辑")
    private String viewSql;
    /**
     * 上次同步生效的 SELECT：与 viewSql 纯文本比对得出「需重新生成/更新视图」漂移标记，不读数据库目录
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "上次同步生效的SELECT：与viewSql文本比对得漂移标记")
    private String viewSyncedSql;
    /**
     * 租户/公司隔离过滤时 comp_id 为空的行视为平台共享行，对所有租户可见（注册式通用开关，任何模型可声明）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "租户/公司隔离过滤时comp_id为空的行视为平台共享行，对所有租户可见")
    private Boolean sharedRowVisible;
    /**
     * 模型存储类型：LOCAL 平台库（默认）/ EXTERNAL 外部只读数据源（不建表、只读、禁止绑定可编辑工作流）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "模型存储类型：LOCAL 平台库（默认）/ EXTERNAL 外部只读数据源（不建表、只读、禁止绑定可编辑工作流）")
    private String storageType;
}
