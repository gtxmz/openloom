package com.openloom.core.domain.bizDesign;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

/**
 * {@link SysBizDataModelEntity}
 */
@Data
public class SysBizDataModelDTO {
    protected Long id;
    @NotNull(message = "所属业务ID不能为空")
    private Long businessId;
    @NotBlank(message = "模型名称不能为空")
    @Length(max = 50, message = "模型名称长度不能超过50个字符")
    private String name;
    @NotBlank(message = "数据库表名不能为空")
    @Length(max = 50, message = "数据库表名长度不能超过50个字符")
    private String code;
    @NotBlank(message = "模型类型不能为空")
    @Length(max = 10, message = "模型类型长度不能超过10个字符")
    private String modelType;
    private Long mainModelId;
    @Length(max = 20, message = "关联关系长度不能超过20个字符")
    private String relation;
    private List<String> tableTypes;
    /**
     * 索引定义（保存后需点击「同步到数据库」才会生效）
     */
    private List<ModelIndex> indexes;
    @Length(max = 500, message = "描述长度不能超过500个字符")
    private String description;
    /**
     * 是否导入自系统平台表（sys_ 前缀）：表结构只读，仅允许「从表结构刷新配置」（数据库→配置），禁止通过配置同步表结构（配置→数据库）
     */
    private Boolean sysTable;
    /**
     * 数据来源：table 物理表（默认，空视为 table）/ dbView 数据库视图
     */
    @Length(max = 20, message = "数据来源长度不能超过20个字符")
    private String sourceType;
    /**
     * 视图配置态定义：非空=配置生成维护（后端保存时生成 viewSql），为空=手写 SQL 维护
     */
    private ViewConfig viewConfig;
    /**
     * 视图权威 SELECT（单条语句）：配置态由后端生成，手写态由配置者编辑
     */
    private String viewSql;
    /**
     * 上次同步生效的 SELECT（后端在同步成功后维护，与 viewSql 比对得漂移标记）
     */
    private String viewSyncedSql;
    /**
     * 租户/公司隔离过滤时 comp_id 为空的行视为平台共享行，对所有租户可见
     */
    private Boolean sharedRowVisible;

    /**
     * 模型存储类型：LOCAL 平台库（默认，空视为LOCAL）/ EXTERNAL 外部只读数据源
     */
    @Length(max = 20, message = "存储类型长度不能超过20个字符")
    private String storageType;

    public SysBizDataModelEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizDataModelEntity.class);
    }
}
